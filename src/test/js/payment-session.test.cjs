const test = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const sourcePath = join(__dirname, '../../main/resources/static/frontend/js/api.js');
const source = readFileSync(sourcePath, 'utf8');

function client(code, status = 401) {
  const values = new Map([['frm_token', 'fixture-token'], ['frm_user', 'fixture-user']]);
  const storage = {
    getItem: key => values.get(key),
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key)
  };
  const redirects = [];
  const context = {
    window: {}, Headers, FormData, crypto: globalThis.crypto,
    localStorage: storage, sessionStorage: storage,
    location: { pathname: '/frontend/user-dashboard.html', replace: path => redirects.push(path) },
    fetch: async () => Response.json({ code, error: 'Fixture notice' }, { status })
  };
  vm.runInNewContext(source, context, { filename: sourcePath });
  return { api: context.window.API, values, redirects, context };
}

test('wrong PIN leaves the authenticated session available to refresh history', async () => {
  const { api, values, redirects } = client('INVALID_PIN');
  await assert.rejects(api.makePayment({}), error => error.data.code === 'INVALID_PIN');
  assert.equal(values.get('frm_token'), 'fixture-token');
  assert.deepEqual(redirects, []);
});

for (const [code, status] of [['SESSION_EXPIRED', 401], ['SESSION_INVALID', 401], ['PAYMENT_BLOCKED', 403]]) {
  test(code + ' returns both payment forms to login with a notice', async () => {
    for (const action of ['makePayment', 'verifySecurityChallenge']) {
      const { api, values, redirects } = client(code, status);
      await assert.rejects(api[action]({}), error => error.data.code === code);
      assert.equal(values.has('frm_token'), false);
      assert.equal(values.has('frm_user'), false);
      assert.equal(values.get('frm_login_notice'), 'Fixture notice');
      assert.deepEqual(redirects, ['login.html']);
    }
  });
}

test('late session error cannot clear a newer login', async () => {
  const { api, values, redirects } = client('SESSION_INVALID');
  const pending = api.makePayment({});
  values.set('frm_token', 'replacement-token');
  await assert.rejects(pending);
  assert.equal(values.get('frm_token'), 'replacement-token');
  assert.deepEqual(redirects, []);
});

test('retry reuses key and exact original coordinates after location drift', () => {
  const { context, values } = client('SESSION_INVALID');
  const first = context.preparePaymentAttempt(42, 100, 28.1, 77.1, () => true);
  const retry = context.preparePaymentAttempt(42, 100, 28.2, 77.2, () => false);
  assert.equal(retry.idempotencyKey, first.idempotencyKey);
  assert.equal(retry.latitude, first.latitude);
  assert.equal(retry.longitude, first.longitude);
  const persisted = JSON.parse(values.get('frm_payment_attempt_42'));
  assert.deepEqual(Object.keys(persisted).sort(), ['amount', 'idempotencyKey', 'latitude', 'longitude']);
});

test('changing unresolved payment amount requires explicit confirmation', () => {
  const { context } = client('SESSION_INVALID');
  const first = context.preparePaymentAttempt(42, 100, 28, 77, () => true);
  assert.equal(context.preparePaymentAttempt(42, 200, 28, 77, () => false), null);
  assert.equal(context.pendingPayment(42).idempotencyKey, first.idempotencyKey);
  const next = context.preparePaymentAttempt(42, 200, 28, 77, () => true);
  assert.notEqual(next.idempotencyKey, first.idempotencyKey);
});

test('confirmed result clears only its own key and next payment gets a new key', () => {
  const { context } = client('SESSION_INVALID');
  const first = context.preparePaymentAttempt(42, 100, 28, 77, () => true);
  context.clearPaymentAttempt(42, 'older-key');
  assert.equal(context.pendingPayment(42).idempotencyKey, first.idempotencyKey);
  context.clearPaymentAttempt(42, first.idempotencyKey);
  assert.equal(context.pendingPayment(42), null);
  const next = context.preparePaymentAttempt(42, 100, 28, 77, () => true);
  assert.notEqual(next.idempotencyKey, first.idempotencyKey);
  assert.equal(context.pendingPayment(43), null);
});

test('unknown results retain attempt key while recorded declines are terminal', () => {
  const { context } = client('SESSION_INVALID');
  for (const data of [undefined, {code: 'SESSION_INVALID'}, {code: 'PAYMENT_BLOCKED'}, {code: 'FRAUD_ANALYSIS_UNAVAILABLE'}, {code: 'PAYMENT_BUSY'}]) {
    assert.equal(context.isConfirmedPaymentError({data}), false);
  }
  for (const data of [{code: 'INVALID_PIN'}, {code: 'PAYMENT_BLOCKED', transactionId: 'TXN-123'}, {code: 'IDEMPOTENCY_CONFLICT'}]) {
    assert.equal(context.isConfirmedPaymentError({data}), true);
  }
});
