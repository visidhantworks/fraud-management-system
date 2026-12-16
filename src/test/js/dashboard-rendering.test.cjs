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

test('admin filters have programmatic labels and the behavior modal is a native named dialog', () => {
  const html = readFileSync(join(frontend, 'admin-dashboard.html'), 'utf8');
  for (const id of ['searchInput', 'statusFilter', 'riskSort', 'dateSort']) {
    assert.match(html, new RegExp('<label[^>]*for="' + id + '"[^>]*>[^<]+</label>'));
  }
  assert.match(html, /<dialog\s+id="behaviorModalOverlay"[^>]*aria-labelledby="behaviorModalTitle"/);
  assert.match(html, /<\/dialog>/);
  assert.match(html, /<caption[^>]*>Monitored payment transactions<\/caption>/);
});

test('missing risk policy does not crash rows or invent a risk classification', () => {
  const ctx = loadDashboard('admin-dashboard.js');
  assert.equal(ctx.riskClass(180), 'muted');
  assert.equal(ctx.riskClass(null), 'muted');
  vm.runInContext('riskPolicy = {blockThreshold:200, challengeThreshold:175}', ctx);
  assert.equal(ctx.riskClass(174), 'risk-low');
  assert.equal(ctx.riskClass(175), 'risk-med');
  assert.equal(ctx.riskClass(200), 'risk-high');
  assert.equal(ctx.riskClass('not a score'), 'muted');
});

test('native behavior dialog opens and restores body scrolling on any close route', () => {
  const ctx = loadDashboard('admin-dashboard.js');
  const elements = new Map();
  ctx.document.body = {style: {overflow: ''}};
  ctx.document.getElementById = id => {
    if (!elements.has(id)) {
      const listeners = new Map();
      elements.set(id, {
        id, listeners, textContent: '', className: '', classList: {add() {}},
        addEventListener(type, handler) { listeners.set(type, handler); }
      });
    }
    return elements.get(id);
  };
  const dialog = ctx.document.getElementById('behaviorModalOverlay');
  dialog.open = false;
  dialog.showModal = () => { dialog.open = true; };
  dialog.close = () => { dialog.open = false; dialog.listeners.get('close')(); };
  ctx.bindControls();
  ctx.openBehaviorModal({transactionId: 'TXN-1', behaviorCategory: 'NORMAL'});
  assert.equal(dialog.open, true);
  assert.equal(ctx.document.body.style.overflow, 'hidden');
  assert.equal(ctx.document.getElementById('behaviorTransactionId').textContent, 'Transaction: TXN-1');
  ctx.closeBehaviorModal();
  assert.equal(dialog.open, false);
  assert.equal(ctx.document.body.style.overflow, '');
  ctx.openBehaviorModal({transactionId: 'TXN-2'});
  // Native escape/cancel closes the dialog independently of a click handler.
  dialog.close();
  assert.equal(ctx.document.body.style.overflow, '');
});

test('dashboard event entry point is synchronous and handles loader rejections', async () => {
  const ctx = loadDashboard('admin-dashboard.js');
  let alert;
  ctx.loadTransactions = () => Promise.reject(new Error('Dashboard unavailable'));
  ctx.showAdminAlert = (message, type) => { alert = {message, type}; };
  assert.equal(ctx.requestTransactions(), undefined);
  await Promise.resolve();
  assert.deepEqual(alert, {message: 'Dashboard unavailable', type: 'error'});
});
