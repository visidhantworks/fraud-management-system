const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');

const frontend = join(__dirname, '../../main/resources/static/frontend');

function element(tag) {
  return {
    tag,
    children: [],
    textContent: '',
    className: '',
    dataset: {},
    appendChild(child) { this.children.push(child); return child; },
    replaceChildren(...children) { this.children = children; },
    addEventListener() {},
    set innerHTML(_) { throw new Error('Dashboard must not parse API values as HTML'); }
  };
}

function loadDashboard(name) {
  const context = vm.createContext({
    document: { createElement: element, addEventListener() {} },
    performance: { now: () => 0 },
  });
  for (const filename of ['ui.js', name]) {
    const sourcePath = join(frontend, 'js', filename);
    vm.runInContext(readFileSync(sourcePath, 'utf8'), context, { filename: sourcePath });
  }
  return context;
}

test('admin rows treat names and untrusted status strings as text and use fixed CSS classes', () => {
  const ctx = loadDashboard('admin-dashboard.js');
  vm.runInContext('riskPolicy = {blockThreshold:200, challengeThreshold:175}', ctx);
  const unsafe = '<img src=x onerror=alert(1)>';
  const tx = {transactionId: unsafe, userName: unsafe, status: unsafe, combinedRisk: 180, triggeredRules:[unsafe]};
  const row = ctx.renderTransactionRow(tx);
  assert.equal(row.children[0].children[0].textContent, unsafe);
  assert.equal(row.children[1].textContent, unsafe);
  assert.equal(row.children[7].children[0].children[0].textContent, unsafe);
  assert.equal(row.children[9].children[0].className, 'status-badge status-unknown');
});

test('user history shows expired payments and never interprets a status as a CSS attribute', () => {
  const ctx = loadDashboard('user-dashboard.js');
  const unsafe = '"><img src=x>';
  const unknown = ctx.renderHistoryRow({transactionId: unsafe, amount:10, status:unsafe});
  assert.equal(unknown.children[0].children[0].textContent, unsafe);
  assert.equal(unknown.children[3].children[0].className, 'status-badge status-unknown');
  const cancelled = ctx.renderHistoryRow({status:'FAILED', challengeExpired:true, amount:10});
  assert.equal(cancelled.children[3].children[0].textContent, 'Cancelled (expired)');
});

test('both dashboard pages load the shared renderer before their own script', () => {
  for (const name of ['admin-dashboard', 'user-dashboard']) {
    const html = readFileSync(join(frontend, name + '.html'), 'utf8');
    assert.ok(html.indexOf('js/ui.js') >= 0);
    assert.ok(html.indexOf('js/ui.js') < html.indexOf('js/' + name + '.js'));
  }
});
