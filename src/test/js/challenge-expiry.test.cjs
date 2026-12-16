const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');

const sourcePath = join(__dirname, '../../main/resources/static/frontend/js/user-dashboard.js');
const source = readFileSync(sourcePath, 'utf8');
const PENDING = 'SECURITY_CHALLENGE_REQUIRED';

function dashboard() {
  let now = 0;
  let tick = null;
  const calls = [];
  const rendered = [];
  const elements = new Map();
  const get = id => {
    if (!elements.has(id)) elements.set(id, {
      textContent: '', value: '', disabled: false, open: false, dataset: {},
      classList: { add() {}, remove() {} },
      showModal() { this.open = true; }, close() { this.open = false; },
    });
    return elements.get(id);
  };
  const context = vm.createContext({
    document: { addEventListener() {}, getElementById: get },
    performance: { now: () => now },
    setInterval: callback => { tick = callback; return 1; },
    clearInterval: () => { tick = null; },
    API: { getPaymentStatus: async id => {
      calls.push(id);
      return {transactionId: id, status: 'FAILED', challengeExpired: true, message: 'Payment cancelled'};
    }},
  });
  vm.runInContext(source, context, { filename: sourcePath });
  context.setButtonLoading = (button, busy) => { button.disabled = busy; };
  context.renderPaymentResult = tx => rendered.push(tx);
  context.loadMyTransactions = async () => {};
  context.showAlert = () => {};
  return {
    context, calls, rendered, get, advance: ms => { now += ms; if (tick) tick(); },
  };
}

function pending(ms = 120000) {
  return { transactionId: 'TXN-test', status: PENDING, amount: 100,
    securityQuestion: 'Question?', challengeRemainingMillis: ms,
    challengeExpiresAt: '2000-01-01T00:00:00Z' };
}

test('server duration drives the countdown even when browser wall clock is wrong', () => {
  const {context} = dashboard();
  const tx = pending();
  context.captureChallengeDeadline(tx, 1000, 9999999999999);
  assert.equal(context.challengeRemainingMillis(tx, 1000), 120000);
  assert.equal(context.formatChallengeCountdown(120000), '02:00');
  assert.equal(context.challengeExpired(tx, 120999), false);
  assert.equal(context.challengeExpired(tx, 121000), true);
});

test('resuming a pending challenge does not reset its countdown', () => {
  const {context} = dashboard();
  const tx = pending(45000);
  context.captureChallengeDeadline(tx, 1000);
  context.captureChallengeDeadline(tx, 21000);
  assert.equal(context.challengeRemainingMillis(tx, 21000), 25000);
  assert.equal(context.formatChallengeCountdown(25000), '00:25');
});

test('modal reaches deadline, confirms actual payment state and renders cancellation', async () => {
  const {context, advance, calls, rendered, get} = dashboard();
  context.openChallenge(pending());
  assert.equal(get('challengeExpiry').textContent, 'Time remaining: 02:00');
  advance(119000);
  assert.deepEqual(calls, []);
  assert.equal(get('challengeExpiry').textContent, 'Time remaining: 00:01');
  advance(1000);
  await new Promise(setImmediate);
  assert.deepEqual(calls, ['TXN-test']);
  assert.equal(get('securityChallenge').open, false);
  assert.equal(rendered[0].status, 'FAILED');
  assert.equal(rendered[0].challengeExpired, true);
});

test('countdown does not invent cancellation while a verification request is in flight', async () => {
  const {context, advance, calls, rendered} = dashboard();
  context.openChallenge(pending(1000));
  vm.runInContext('challengeBusy = true', context);
  advance(1000);
  await new Promise(setImmediate);
  assert.deepEqual(calls, []);
  assert.deepEqual(rendered, []);
});

test('already approved payment is not marked expired merely because time elapsed', () => {
  const {context} = dashboard();
  const tx = {...pending(), status: 'SUCCESS', challengeExpired: false};
  assert.equal(context.challengeExpired(tx, 999999), false);
});
