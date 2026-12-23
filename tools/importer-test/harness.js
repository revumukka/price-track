/* Mock costco.com page environment for assets/costco_receipts.js and costco_capture.js.
 * Run on macOS with: swift tools/importer-test/run.swift
 * The runner sets SCENARIO before loading this file. */
var window = globalThis;
var messages = [];
var calls = [];

/* --- base64 helpers (JavaScriptCore has no atob/btoa) --- */
var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
window.btoa = function (s) {
  var out = '';
  for (var i = 0; i < s.length; i += 3) {
    var a = s.charCodeAt(i), b = s.charCodeAt(i + 1), c = s.charCodeAt(i + 2);
    var n = (a << 16) | ((b || 0) << 8) | (c || 0);
    out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + (isNaN(b) ? '=' : B64[(n >> 6) & 63]) + (isNaN(c) ? '=' : B64[n & 63]);
  }
  return out;
};
window.atob = function (s) {
  s = String(s).replace(/=+$/, '');
  var out = '', bits = 0, value = 0;
  for (var i = 0; i < s.length; i++) {
    var idx = B64.indexOf(s[i]);
    if (idx < 0) { throw new Error('bad base64'); }
    value = (value << 6) | idx; bits += 6;
    if (bits >= 8) { bits -= 8; out += String.fromCharCode((value >> bits) & 255); }
  }
  return out;
};
window.escape = window.escape || function (s) { return s; };
function b64url(obj) { return btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); }
function jwt(payload) { return b64url({ alg: 'RS256', typ: 'JWT' }) + '.' + b64url(payload) + '.c2lnbmF0dXJlc2lnbmF0dXJl'; }
var FUTURE = Math.floor(Date.now() / 1000) + 3600;
var PAST = Math.floor(Date.now() / 1000) - 3600;

var LEGACY_TOKEN = jwt({ iss: 'https://signin.costco.com/tenant/v2.0/', aud: 'cid-456', exp: FUTURE, sub: 'legacy' });
var MSAL_ID = jwt({ iss: 'https://costcob2c.b2clogin.com/tenant/v2.0/', aud: 'msal-client', exp: FUTURE, nonce: 'n' });
var MSAL_ACCESS = jwt({ iss: 'https://costcob2c.b2clogin.com/tenant/v2.0/', aud: 'api', exp: FUTURE, scp: 'read' });
var MSAL_EXPIRED = jwt({ iss: 'https://costcob2c.b2clogin.com/tenant/v2.0/', aud: 'msal-client', exp: PAST });
var CAPTURED_TOKEN = jwt({ iss: 'https://signin.costco.com/x', aud: 'captured', exp: FUTURE });

/* --- storage mocks --- */
function makeStore(data) {
  var keys = Object.keys(data);
  return {
    get length() { return keys.length; },
    key: function (i) { return keys[i]; },
    getItem: function (k) { return Object.prototype.hasOwnProperty.call(data, k) ? data[k] : null; }
  };
}
var local = {};
var session = {};
var HOME = '0f3c9b2a-1111-2222-3333-444455556666.9d8e7f6a-aaaa-bbbb-cccc-ddddeeeeffff';
if (SCENARIO === 'legacy') { local = { idToken: LEGACY_TOKEN, clientID: 'cid-456' }; }
if (SCENARIO === 'member') { local = { idToken: LEGACY_TOKEN, clientID: 'cid-456', memberInfo: JSON.stringify({ name: 'Pat', membershipNumber: '111122223333' }) }; }
if (SCENARIO === 'msal') {
  local['msal.token.keys.msal-client'] = JSON.stringify({ idToken: [HOME + '-costcob2c.b2clogin.com-idtoken-msal-client'] });
  local[HOME + '-costcob2c.b2clogin.com-idtoken-msal-client-tenant---'] = JSON.stringify({
    credentialType: 'IdToken', homeAccountId: HOME, environment: 'costcob2c.b2clogin.com', clientId: 'msal-client', secret: MSAL_ID
  });
  local[HOME + '-costcob2c.b2clogin.com-accesstoken-msal-client-tenant-read'] = JSON.stringify({
    credentialType: 'AccessToken', homeAccountId: HOME, clientId: 'msal-client', secret: MSAL_ACCESS
  });
  session['old-' + HOME + '-idtoken'] = JSON.stringify({ credentialType: 'IdToken', clientId: 'msal-client', secret: MSAL_EXPIRED });
  local.theme = 'light';
}
window.localStorage = makeStore(local);
window.sessionStorage = makeStore(session);

/* --- page mocks --- */
var SIGNED_OUT = SCENARIO === 'signedout';
window.location = { pathname: SIGNED_OUT ? '/LogonForm' : '/AccountDetails', hash: '', href: 'https://www.costco.com/AccountDetails', hostname: 'www.costco.com' };
window.document = {
  cookie: 'WC_SESSION=abc; theme=dark',
  body: { innerText: SIGNED_OUT ? 'Sign In / Register  Cart' : 'Account  Cart  Account Details  you@example.com' },
  querySelector: function (sel) { return SIGNED_OUT && sel.indexOf('password') >= 0 ? {} : null; },
  querySelectorAll: function () {
    return [{ href: 'https://www.costco.com/Warehouse' }, { href: 'https://www.costco.com/myaccount/#/app/abc/ordersandpurchases' }];
  }
};
window.URL = window.URL || function (u) {
  var m = /^https?:\/\/([^/]+)/.exec(String(u));
  this.hostname = m ? m[1] : 'www.costco.com';
};
window.setTimeout = function (fn) { Promise.resolve().then(fn); return 0; };
window.PriceTrackBridge = {
  postMessage: function (s) {
    var m = JSON.parse(s);
    messages.push(m);
    // attempt2: the Orders page makes its own API call only after the importer starts waiting.
    if (SCENARIO === 'attempt2' && m.type === 'progress' && /Waiting/.test(m.message || '')) {
      window.__cpwCaptured = { headers: { 'costco-x-authorization': 'Bearer ' + CAPTURED_TOKEN, 'costco-x-wcs-clientid': 'late-cid' }, url: 'ecom-api.costco.com', at: Date.now() };
    }
  }
};

/* --- Costco API mock --- */
var R1 = { transactionBarcode: '21000100000002612050001', transactionDate: '2026-12-05', warehouseNumber: 1001, warehouseName: 'MAIN', total: 49.99, totalItemCount: 1,
  itemArray: [{ itemNumber: '1648210', itemDescription01: 'HUGGIES', unit: 1, amount: 49.99 }] };
var R2 = { transactionBarcode: '21000100000002612100002', transactionDate: '2026-12-10', warehouseNumber: 1001, warehouseName: 'MAIN', total: 3.99, totalItemCount: 1 };
var R2_DETAIL = { transactionBarcode: R2.transactionBarcode, itemArray: [{ itemNumber: '782796', itemDescription01: 'KS WATER', unit: 1, amount: 3.99 }] };
var G1 = { transactionBarcode: '31000300000002612110003', receiptType: 'Gas Station', transactionDate: '2026-12-11', totalItemCount: 1 };
var listCalls = 0;

window.fetch = function (url, init) {
  init = init || {};
  if (String(url).indexOf('graphql') < 0) {
    return Promise.resolve({ status: 200, ok: true, text: function () { return Promise.resolve('{}'); } });
  }
  var body = JSON.parse(init.body);
  var headers = init.headers || {};
  calls.push({ url: url, headers: headers, query: body.query, variables: body.variables, credentials: init.credentials });
  var auth = headers['Costco-X-Authorization'];
  if (!auth) {
    return Promise.resolve({ status: 401, ok: false, text: function () { return Promise.resolve('{"message":"unauthorized"}'); } });
  }
  var payload;
  if (body.query.indexOf('$barcode') >= 0) {
    payload = { data: { receiptsWithCounts: { receipts: [R2_DETAIL] } } };
  } else if (body.query.indexOf('instantSavings') >= 0) {
    payload = { errors: [{ message: 'Cannot query field "instantSavings" on type "Receipt".' }], data: null };
  } else {
    listCalls++;
    var receipts = listCalls === 1 ? [R1, R2, G1] : listCalls === 2 ? [R1] : [];
    payload = { data: { receiptsWithCounts: { receipts: receipts } } };
  }
  var text = JSON.stringify(payload);
  return Promise.resolve({ status: 200, ok: true, text: function () { return Promise.resolve(text); } });
};

/* Runs after costco_capture.js is installed: the site's own API call that the capture should record. */
function preImport() {
  if (SCENARIO === 'captured') {
    window.fetch('https://ecom-api.costco.com/ebusiness/order/v1/orders/receipts', {
      headers: { 'Costco-X-Authorization': 'Bearer ' + CAPTURED_TOKEN, 'costco-x-wcs-clientid': 'cap-cid', 'client-identifier': 'site-ident', 'costco.env': 'ecom' }
    });
    window.fetch('https://tracker.example.com/pixel', { headers: { 'costco-x-authorization': 'Bearer LEAK' } });
  }

}

function results() {
  var failures = [];
  function check(cond, msg) { if (!cond) { failures.push(msg); } }
  var done = messages.filter(function (m) { return m.type === 'done'; })[0];
  var errors = messages.filter(function (m) { return m.type === 'error'; });
  var nav = messages.filter(function (m) { return m.type === 'navigate'; })[0];
  var diag = (messages.filter(function (m) { return m.type === 'diag'; }).pop() || {}).data;
  var receipts = [].concat.apply([], messages.filter(function (m) { return m.type === 'receipts'; }).map(function (m) { return m.receipts; }));
  var diagText = JSON.stringify(diag || {});
  [LEGACY_TOKEN, MSAL_ID, MSAL_ACCESS, CAPTURED_TOKEN, 'you@example.com', 'WC_SESSION=abc', 'abc;'].forEach(function (secret) {
    check(diagText.indexOf(secret) < 0, 'diagnostics leaked a secret value');
  });
  check(diagText.indexOf('0f3c9b2a-1111') < 0, 'diagnostics leaked an account id in a key name');

  function expectImport(auth, clientId) {
    check(errors.length === 0, 'unexpected error: ' + JSON.stringify(errors));
    check(done && done.count === 3, 'expected 3 receipts, got ' + (done && done.count));
    check(receipts.length === 3, 'expected 3 receipts posted, got ' + receipts.length);
    var r2 = receipts.filter(function (r) { return r.transactionBarcode === R2.transactionBarcode; })[0];
    check(r2 && r2.itemArray && r2.itemArray.length === 1, 'detail query did not fill itemArray for R2');
    var gql = calls.filter(function (c) { return String(c.url).indexOf('graphql') >= 0; });
    check(gql.length > 0 && gql.every(function (c) { return c.url === 'https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql'; }), 'wrong endpoint');
    check(gql.every(function (c) { return c.headers['Costco-X-Authorization'] === auth; }), 'wrong bearer: ' + (gql[0] && gql[0].headers['Costco-X-Authorization'] || '').slice(0, 20));
    check(gql.every(function (c) { return c.headers['Costco-X-Wcs-Clientid'] === clientId; }), 'wrong client id: ' + (gql[0] && gql[0].headers['Costco-X-Wcs-Clientid']));
    check(gql.filter(function (c) { return c.query.indexOf('$barcode') >= 0; }).length === 1, 'expected exactly one detail query (gas skipped)');
    check(gql.slice(1).filter(function (c) { return c.query.indexOf('$barcode') < 0; }).every(function (c) { return c.query.indexOf('instantSavings') < 0; }), 'pruned field queried again');
    check(gql[0].variables.documentType === 'all' && gql[0].variables.documentSubType === 'all', 'documentType/subType not "all"');
    check(/^\d{2}\/\d{2}\/\d{4}$/.test(gql[0].variables.startDate), 'dates should be MM/DD/YYYY');
    check(!!diag, 'no diagnostics posted');
  }

  if (SCENARIO === 'legacy') {
    expectImport('Bearer ' + LEGACY_TOKEN, 'cid-456');
    check(diag && diag.strategies[0] === 'storage', 'expected storage strategy');
  } else if (SCENARIO === 'member') {
    expectImport('Bearer ' + LEGACY_TOKEN, 'cid-456');
    var acct = messages.filter(function (m) { return m.type === 'account'; })[0];
    check(acct && acct.membershipNumber === '111122223333', 'membership hint not posted');
    check(diagText.indexOf('111122223333') < 0 && diagText.indexOf('Pat') < 0, 'diagnostics leaked membership details');
    var gql0 = calls.filter(function (c) { return String(c.url).indexOf('graphql') >= 0; })[0];
    check(gql0 && gql0.query.indexOf('membershipNumber') >= 0, 'membershipNumber not requested');
  } else if (SCENARIO === 'msal') {
    expectImport('Bearer ' + MSAL_ID, 'msal-client');
    check(diag && diag.storage.some(function (e) { return e.msal && e.jwt; }), 'MSAL entry not flagged in diagnostics');
    check(diag && diag.storage.some(function (e) { return e.expired; }), 'expired token not flagged');
  } else if (SCENARIO === 'captured') {
    expectImport('Bearer ' + CAPTURED_TOKEN, 'cap-cid');
    var gql = calls.filter(function (c) { return String(c.url).indexOf('graphql') >= 0; });
    check(gql[0] && gql[0].headers['Client-Identifier'] === 'site-ident', 'captured client-identifier not reused');
    check(diag && diag.captureInstalled === true, 'capture script not detected');
    check(diag && diag.capturedHeaders.indexOf('costco-x-authorization') >= 0, 'captured header names missing');
    check(!(window.__cpwCaptured && JSON.stringify(window.__cpwCaptured).indexOf('LEAK') >= 0), 'captured a non-Costco host');
  } else if (SCENARIO === 'navigate') {
    check(errors.length === 0, 'navigate scenario should not error: ' + JSON.stringify(errors));
    check(nav && /ordersandpurchases/.test(nav.url), 'expected a navigate message to the Orders page link');
    check(calls.length === 0, 'no API calls expected before navigation');
  } else if (SCENARIO === 'attempt2') {
    expectImport('Bearer ' + CAPTURED_TOKEN, 'late-cid');
    check(diag && diag.strategies.indexOf('wait-capture') >= 0, 'expected wait-capture strategy');
  } else if (SCENARIO === 'cookie') {
    check(errors.length === 1 && /^NO_SESSION/.test(errors[0].message), 'expected NO_SESSION, got ' + JSON.stringify(errors));
    check(calls.length > 0 && calls[0].credentials === 'include' && !calls[0].headers['Costco-X-Authorization'], 'cookie fallback should send credentials without a bearer');
    check(diag && diag.http.indexOf(401) >= 0, 'HTTP 401 not recorded in diagnostics');
  } else if (SCENARIO === 'signedout') {
    check(errors.length === 1 && /^NOT_SIGNED_IN/.test(errors[0].message), 'expected NOT_SIGNED_IN, got ' + JSON.stringify(errors));
    check(calls.length === 0, 'no API calls expected when signed out');
    check(diag && diag.signedOutCues.length > 0, 'signed-out cues missing');
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO + ' (' + calls.length + ' requests, ' + receipts.length + ' receipts)';
}
