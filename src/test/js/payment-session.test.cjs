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
    fetch: async path => path === "/api/auth/csrf"
      ? Response.json({headerName: "X-XSRF-TOKEN", token: "fixture-csrf"})
      : Response.json({ code, error: 'Fixture notice' }, { status })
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

test('all mutation APIs send CSRF headers while GET history does not need a bootstrap', async () => {
  const { api, context } = client('SESSION_INVALID');
  const calls = [];
  let generation = 0;
  context.fetch = async (path, options) => {
    calls.push({path, headers: new Headers(options.headers), options});
    if (path === '/api/auth/csrf') {
      generation++;
      return Response.json({headerName: 'X-XSRF-TOKEN', token: 'csrf-' + generation});
    }
    return Response.json({status: 'SUCCESS'});
  };
  await api.getMyTransactions();
  assert.equal(generation, 0);
  await api.login('fixture@example.invalid', 'fixture');
  await api.makePayment({idempotencyKey: 'fixture'});
  await api.verifySecurityChallenge({transactionId: 'fixture', answer: 'fixture'});
  await api.logout();
  assert.equal(generation, 2, 'successful login invalidates the previous CSRF cookie/token');
  for (const call of calls.filter(call => call.options.method === 'POST')) {
    assert.ok(call.headers.get('X-XSRF-TOKEN'));
    assert.equal(call.options.credentials, 'same-origin');
  }
  assert.equal(calls.find(call => call.path === '/api/auth/login').headers.get('Authorization'), null);
  assert.equal(calls.find(call => call.path === '/api/transactions').headers.get('Authorization'), 'Bearer fixture-token');
  assert.equal(calls.find(call => call.path === '/api/transactions/my').headers.get('X-XSRF-TOKEN'), null);
});

test('explicit CSRF filter rejection refreshes once and preserves the exact payment body', async () => {
  const { api, context, values } = client('SESSION_INVALID');
  let bootstraps = 0;
  const attempts = [];
  context.fetch = async (path, options) => {
    if (path === '/api/auth/csrf') {
      bootstraps++;
      return Response.json({headerName: 'X-XSRF-TOKEN', token: 'csrf-' + bootstraps});
    }
    attempts.push({body: options.body, token: options.headers.get('X-XSRF-TOKEN')});
    if (attempts.length === 1) return Response.json({code: 'CSRF_INVALID'}, {status: 403});
    return Response.json({status: 'SUCCESS'});
  };
  const payload = {idempotencyKey: 'same-fixture-key', amount: 100};
  assert.equal((await api.makePayment(payload)).status, 'SUCCESS');
  assert.equal(bootstraps, 2);
  assert.deepEqual(attempts.map(attempt => attempt.token), ['csrf-1', 'csrf-2']);
  assert.equal(attempts[0].body, attempts[1].body);
  assert.equal(values.get('frm_token'), 'fixture-token');
});

test('a normal payment denial never triggers a CSRF retry', async () => {
  const { api, context } = client('SESSION_INVALID');
  let attempts = 0;
  context.fetch = async path => {
    if (path === '/api/auth/csrf') return Response.json({headerName: 'X-XSRF-TOKEN', token: 'fixture-csrf'});
    attempts++;
    return Response.json({code: 'PAYMENT_BLOCKED'}, {status: 403});
  };
  await assert.rejects(api.makePayment({}), error => error.data.code === 'PAYMENT_BLOCKED');
  assert.equal(attempts, 1);
});

test('a missing or malformed bootstrap token prevents mutation requests', async () => {
  const { api, context } = client('SESSION_INVALID');
  let attempts = 0;
  context.fetch = async path => {
    if (path === '/api/auth/csrf') return Response.json({headerName: 'X-XSRF-TOKEN', token: ''});
    attempts++;
    throw new Error('Mutation must not be sent');
  };
  await assert.rejects(api.makePayment({}), error => error.message.includes('security token'));
  assert.equal(attempts, 0);
});

test('a repeated explicit CSRF rejection is not retried indefinitely', async () => {
  const { api, context } = client('SESSION_INVALID');
  let bootstraps = 0;
  let attempts = 0;
  context.fetch = async path => {
    if (path === '/api/auth/csrf') {
      bootstraps++;
      return Response.json({headerName: 'X-XSRF-TOKEN', token: 'csrf-' + bootstraps});
    }
    attempts++;
    return Response.json({code: 'CSRF_INVALID'}, {status: 403});
  };
  await assert.rejects(api.makePayment({}), error => error.data.code === 'CSRF_INVALID');
  assert.equal(bootstraps, 2);
  assert.equal(attempts, 2);
});
