/* Mock costco.com page environment for assets/costco_receipts.js and costco_capture.js.
 * Run on macOS with: swift tools/importer-test/run.swift
 * The runner sets SCENARIO before loading this file. All data below is synthetic. */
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

/* --- real-world storage shapes (app 2.2.0 field reports), synthetic values --- */
var TENANT = 'f0e1d2c3-b4a5-4697-8899-aabbccddeeff';
var ID_AUD = 'a3a5186b-1111-4222-8333-944455556666';
var MYACCOUNT_APP = '4900eb1f-0c10-4bd9-99c3-c59e6c1ecebf';
var REAL_ID = jwt({ iss: 'https://signin.costco.com/' + TENANT + '/v2.0/', aud: ID_AUD, exp: FUTURE, sub: 'synthetic-subject', name: 'Pat Example', emails: ['pat@example.com'] });
var AZURE_EXPIRED = jwt({ iss: 'https://signin.costco.com/' + TENANT + '/v2.0/', aud: MYACCOUNT_APP, exp: PAST, name: 'Pat Example' });
var SITE_TOKEN = jwt({ iss: 'https://signin.costco.com/' + TENANT + '/v2.0/', aud: ID_AUD, exp: FUTURE, nonce: 'site-own-token' });
var SITE_IDENT = 'site-ident-7f3a';
var ENDPOINT = 'https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql';

/* --- dates relative to today, so the scenarios work on any day --- */
function dayStart(d) { return new Date(d.getFullYear(), d.getMonth(), d.getDate()); }
var TODAY = dayStart(new Date());
function daysAgo(n) { return new Date(TODAY.getFullYear(), TODAY.getMonth(), TODAY.getDate() - n); }
function p2(n) { return (n < 10 ? '0' : '') + n; }
function iso(d) { return d.getFullYear() + '-' + p2(d.getMonth() + 1) + '-' + p2(d.getDate()); }
function usPad(d) { return p2(d.getMonth() + 1) + '/' + p2(d.getDate()) + '/' + d.getFullYear(); }
function usUnpad(d) { return (d.getMonth() + 1) + '/' + p2(d.getDate()) + '/' + d.getFullYear(); }
function parseUS(s) { var m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(String(s)); return m ? new Date(+m[3], +m[1] - 1, +m[2]) : null; }
function parseISO(s) { var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(s)); return m ? new Date(+m[1], +m[2] - 1, +m[3]) : null; }
function dayDiff(a, b) { return Math.round((dayStart(b).getTime() - dayStart(a).getTime()) / 86400000); }

/* --- scenario configuration for the new capture / replay / refund scenarios --- */
var NEW = {
  'gateway400-passive': { azure: true, format: 'us-pad', siteSpan: 90, siteResponse: 'full', siteDetail: true, trigger: 'navigate', data: 'shop' },
  'gateway400-replay': { azure: true, format: 'us-pad', siteSpan: 90, siteResponse: 'null', siteDetail: false, trigger: 'navigate', data: 'shop' },
  'replay-daterange-iso': { azure: true, format: 'iso-range', siteSpan: 60, siteResponse: 'null', siteDetail: false, trigger: 'navigate', data: 'shop' },
  'replay-us-unpadded': { azure: false, format: 'us-unpad', siteSpan: 30, siteResponse: 'null', siteDetail: false, trigger: 'navigate', data: 'shop' },
  'friend-no-azure': { azure: false, format: 'us-pad', siteSpan: 90, siteResponse: 'full', siteDetail: false, trigger: 'tab', data: 'shop' },
  'refunds': { azure: true, format: 'us-pad', acceptsHardcoded: true, refundVariant: 'accept', data: 'refunds' },
  /* 2.3.3 field report: list without itemArray, detail 400 for documentSubType (escaped error), Refund with a +$4.00 line. */
  'detail400-refund': { azure: false, format: 'us-pad', acceptsHardcoded: true, detailRejectsSubType: true, data: 'detail400' },
  /* 2.3.5: every detail request of ours is rejected; the Orders page opens each receipt itself (UI fallback). */
  'ui-detail': { azure: false, format: 'us-pad', acceptsHardcoded: true, detailNeedsSite: true, ui: true, data: 'detail400' },
  /* 2.5.0: the whole account history in 92-day chunks, stopping after 2 empty chunks; one receipt already saved. */
  'full-history': { azure: false, format: 'us-pad', acceptsHardcoded: true, data: 'history' },
  /* 2.5.0: Costco rejects dates older than about 13 months: the import stops there without an error. */
  'full-history-reject': { azure: false, format: 'us-pad', acceptsHardcoded: true, data: 'history', rejectOlderThan: 400 },
  /* 2.5.0: Costco.com orders from the site's own getOnlineOrders, read passively and then paged by replay. */
  'online-orders': { azure: false, format: 'us-pad', acceptsHardcoded: true, data: 'detail400', siteOrders: true },
  /* 2.5.1 field report: full history where Costco rejects a list field and a detail field; receipts must flow right away. */
  'prune-full': { azure: false, format: 'us-pad', acceptsHardcoded: true, data: 'history', listRejects: 'itemIdentifier', detailRejects: 'fuelGradeDescription' }
};
var CFG = NEW[SCENARIO] || null;
var IMPORT_MODE = CFG && CFG.data === 'history' ? 'full' : 'incremental';

/* --- receipts (synthetic) --- */
var S1 = { transactionBarcode: '21000100000002612050101', transactionDate: iso(daysAgo(5)), _d: daysAgo(5), warehouseNumber: 1001, warehouseName: 'MAIN', receiptType: 'In-Warehouse', transactionType: 'Sales', total: 49.99, totalItemCount: 1,
  itemArray: [{ itemNumber: '1648210', itemDescription01: 'HUGGIES', unit: 1, amount: 49.99 }] };
var S2 = { transactionBarcode: '21000100000002612050102', transactionDate: iso(daysAgo(12)), _d: daysAgo(12), warehouseNumber: 1001, warehouseName: 'MAIN', receiptType: 'In-Warehouse', transactionType: 'Sales', total: 3.99, totalItemCount: 1,
  itemArray: [{ itemNumber: '782796' }] };
var RF1 = { transactionBarcode: '21000100000002612050103', transactionDate: iso(daysAgo(20)), _d: daysAgo(20), warehouseNumber: 1001, warehouseName: 'MAIN', receiptType: 'In-Warehouse', documentType: 'WarehouseReceiptDetail', transactionType: 'Refund', total: -24.99, totalItemCount: -1,
  itemArray: [{ itemNumber: '1111111', itemDescription01: 'BLENDER', unit: -1, amount: -24.99 }] };
var OLD1 = { transactionBarcode: '21000100000002606250104', transactionDate: iso(daysAgo(120)), _d: daysAgo(120), warehouseNumber: 1001, warehouseName: 'MAIN', receiptType: 'In-Warehouse', transactionType: 'Sales', total: 15.49, totalItemCount: 1,
  itemArray: [{ itemNumber: '2222222', itemDescription01: 'KS COFFEE', unit: 1, amount: 15.49 }] };
var PA1 = { transactionBarcode: '21000100000002612050201', transactionDate: iso(daysAgo(8)), _d: daysAgo(8), warehouseNumber: 1001, receiptType: 'In-Warehouse', transactionType: 'Refund', total: -4.00, totalItemCount: 1,
  itemArray: [{ itemNumber: '1648210', itemDescription01: 'PRICE ADJ', itemDescription02: 'HUGGIES', unit: 1, amount: -4.00 }] };
var AMB1 = { transactionBarcode: '21000100000002612050202', transactionDate: iso(daysAgo(9)), _d: daysAgo(9), warehouseNumber: 1001, receiptType: 'In-Warehouse', transactionType: 'Sales', total: 16.49, totalItemCount: 3,
  itemArray: [{ itemNumber: '5555555', itemDescription01: 'KS TOWELS', unit: 1, amount: 19.99 },
    { itemNumber: '368342', itemDescription01: '/5555555', unit: 1, amount: -1.50 },
    { itemNumber: '9999999', itemDescription01: 'ADJ', unit: 1, amount: -2.00 }] };
var PA2 = { transactionBarcode: '21000100000002612050203', transactionDate: iso(daysAgo(10)), _d: daysAgo(10), warehouseNumber: 1001, receiptType: 'In-Warehouse', transactionType: 'Refund', total: -3.00, totalItemCount: 1,
  itemArray: [{ itemNumber: '782796', itemDescription01: 'P/A KS WATER', unit: 0, amount: -3.00 }] };
var RF2 = { transactionBarcode: '21000100000002612050204', transactionDate: iso(daysAgo(15)), _d: daysAgo(15), warehouseNumber: 1001, receiptType: 'Gas Station', transactionType: 'Refund', total: -10.00, totalItemCount: -1,
  itemArray: [{ itemNumber: '000123', itemDescription01: 'UNLEADED', unit: -1, amount: -10.00 }] };
var RF3 = { transactionBarcode: '21000100000002612050205', transactionDate: iso(daysAgo(25)), _d: daysAgo(25), warehouseNumber: 1001, receiptType: 'In-Warehouse', transactionType: 'Refund', total: -15.00, totalItemCount: -1 };
var RF4 = { transactionBarcode: '21000100000002612050206', transactionDate: iso(daysAgo(30)), _d: daysAgo(30), warehouseNumber: 1001, receiptType: 'In-Warehouse', documentSubType: 'refund', transactionType: 'Refund', total: -7.99, totalItemCount: -1,
  itemArray: [{ itemNumber: '4444444', itemDescription01: 'KS SOCKS', unit: -1, amount: -7.99 }] };
var DETAILS = {};
DETAILS[S1.transactionBarcode] = { transactionBarcode: S1.transactionBarcode, itemArray: S1.itemArray };
DETAILS[S2.transactionBarcode] = { transactionBarcode: S2.transactionBarcode, itemArray: [{ itemNumber: '782796', itemDescription01: 'KS WATER', unit: 1, amount: 3.99 }] };
DETAILS[RF3.transactionBarcode] = { transactionBarcode: RF3.transactionBarcode, transactionType: 'Sales', total: 15.00,
  itemArray: [{ itemNumber: '3333333', itemDescription01: 'KS BATTERIES', unit: -1, amount: -15.00 }] };
var J1 = { transactionBarcode: '21000100000002612100301', transactionDate: iso(daysAgo(14)), _d: daysAgo(14), warehouseNumber: 1227, receiptType: 'In-Warehouse',
  documentType: 'WarehouseReceiptDetail', transactionType: 'Sales', total: 17.99, totalItemCount: 1 };
var JR = { transactionBarcode: '21000100000002612220302', transactionDate: iso(daysAgo(2)), _d: daysAgo(2), warehouseNumber: 1227, receiptType: 'In-Warehouse',
  documentType: 'WarehouseReceiptDetail', transactionType: 'Refund', total: 4.00, totalItemCount: 1 };
DETAILS[J1.transactionBarcode] = { transactionBarcode: J1.transactionBarcode, itemArray: [{ itemNumber: '2039306', itemDescription01: 'JS JEAN', unit: 1, amount: 17.99 }] };
DETAILS[JR.transactionBarcode] = { transactionBarcode: JR.transactionBarcode, itemArray: [{ itemNumber: '2039306', itemDescription01: 'JS JEAN', unit: 1, amount: 4.00 }] };
/* Costco's real gateway text: JSON escaped inside JSON, apostrophes as \\u0027. */
var SUBTYPE_FAULT = JSON.stringify({ context: { statusMessage: { statusCode: 'APIGATEWAY.BACKEND.FAULT', errorCode: '400',
  descr: JSON.stringify(JSON.stringify({ errors: [{ errorMessage: "Cannot query field 'documentSubType' on type 'WarehouseReceiptType'. Did you mean 'documentType'?" }] })).replace(/'/g, '\\\\u0027') } } });
var ITEMID_FAULT = SUBTYPE_FAULT.replace('documentSubType', 'itemIdentifier').replace('WarehouseReceiptType', 'WarehouseReceiptItemType');
var subtypeRejections = 0;
var itemIdRejections = 0;
/* --- the Orders page receipt list (UI fallback scenario) --- */
var MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
function wordDate(d) { return MONTH_NAMES[d.getMonth()] + ' ' + d.getDate() + ', ' + d.getFullYear(); }
var uiClicks = [];
var closeClicks = 0;
function uiButton(label, barcode) {
  return { innerText: label, getClientRects: function () { return [1]; }, getAttribute: function () { return null; },
    click: function () { uiClicks.push(barcode); siteOpensReceipt(barcode); } };
}
function uiRow(text, button, list) {
  var row = { innerText: text, parentElement: list, contains: function (b) { return b === button; } };
  button.parentElement = row;
  return row;
}
var UI_LIST = { innerText: '', parentElement: null, contains: function () { return true; } };
var UI_JR = uiButton('View Receipt', JR.transactionBarcode);
var UI_DECOY = uiButton('View Receipt', 'decoy');
var UI_J1 = uiButton('View Receipt', J1.transactionBarcode);
var UI_CLOSE = { innerText: 'Close', getClientRects: function () { return [1]; }, getAttribute: function (n) { return n === 'aria-label' ? 'Close' : null; },
  click: function () { closeClicks++; } };
/* --- full history (synthetic): receipts spread over about 2 years, a gas receipt among them --- */
function hist(n, days, extra) {
  var r = { transactionBarcode: '2100010000000' + String(9000000000 + n), transactionDate: iso(daysAgo(days)), _d: daysAgo(days), warehouseNumber: 1001,
    warehouseName: 'MAIN', receiptType: 'In-Warehouse', documentType: 'WarehouseReceiptDetail', transactionType: 'Sales', total: 10 + n, totalItemCount: 1 };
  Object.keys(extra || {}).forEach(function (k) { r[k] = extra[k]; });
  DETAILS[r.transactionBarcode] = { transactionBarcode: r.transactionBarcode,
    itemArray: [{ itemNumber: String(1100000 + n), itemDescription01: 'SAMPLE ITEM ' + n, unit: 1, amount: 10 + n, itemDepartmentNumber: 13 }] };
  return r;
}
var HIST = [hist(1, 10), hist(2, 100), hist(3, 200, { receiptType: 'Gas Station' }), hist(4, 400), hist(5, 550)];
DETAILS[HIST[2].transactionBarcode] = { transactionBarcode: HIST[2].transactionBarcode,
  itemArray: [{ itemNumber: '300', itemDescription01: 'REGULAR', unit: 1, amount: 41.25, fuelUnitQuantity: 12.5, itemUnitPriceAmount: 3.3 }] };
var IMPORT_KNOWN = CFG && CFG.data === 'history' ? [HIST[1].transactionBarcode] : [];
/* --- Costco.com orders (synthetic) --- */
var ORDERS = [
  { orderNumber: '7001001', orderPlacedDate: iso(daysAgo(3)), orderTotal: 59.98, status: 'Delivered',
    orderLineItems: [{ itemNumber: '1500001', itemDescription: 'SAMPLE BLENDER', orderedTotalQuantity: 2, merchandiseTotalAmount: 59.98 }] },
  { orderNumber: '7001002', orderPlacedDate: iso(daysAgo(20)), orderTotal: 19.99, status: 'Delivered',
    orderLineItems: [{ itemNumber: '1500002', itemDescription: 'SAMPLE TOWELS', orderedTotalQuantity: 1, merchandiseTotalAmount: 19.99 },
      { itemNumber: '1500003', itemDescription: 'SAMPLE LAMP', orderedTotalQuantity: 1, merchandiseTotalAmount: 30.00, status: 'Cancelled' }] },
  { orderNumber: '7001003', orderPlacedDate: iso(daysAgo(60)), orderTotal: 120.00, status: 'Delivered',
    orderLineItems: [{ itemNumber: '1500004', itemDescription: 'SAMPLE CHAIR', orderedTotalQuantity: 1, merchandiseTotalAmount: 120.00 }] }
];
var ORDERS_QUERY = 'query getOnlineOrders($startDate: String!, $endDate: String!, $pageNumber: Int, $pageSize: Int, $warehouseNumber: String!) { getOnlineOrders(startDate: $startDate, endDate: $endDate, pageNumber: $pageNumber, pageSize: $pageSize, warehouseNumber: $warehouseNumber) { pageNumber pageSize totalNumberOfRecords bcOrders { orderHeaderId orderPlacedDate orderNumber orderTotal status orderLineItems { itemNumber itemDescription orderedTotalQuantity merchandiseTotalAmount status } } } }';
var ordersCalls = [];
var DATA = CFG && CFG.data === 'history' ? HIST : CFG && CFG.data === 'refunds' ? [RF1, PA1, AMB1, PA2, RF2, RF3] : CFG && CFG.data === 'detail400' ? [J1, JR] : [S1, S2, RF1, OLD1];
var REFUND_ONLY = [RF4];
uiRow('Refund ' + wordDate(JR._d) + ' INDIANAPOLIS -$4.00 View Receipt', UI_JR, UI_LIST);
uiRow('Purchase ' + wordDate(JR._d) + ' INDIANAPOLIS $25.00 View Receipt', UI_DECOY, UI_LIST);
uiRow('Purchase ' + usPad(J1._d) + ' INDIANAPOLIS $17.99 View Receipt', UI_J1, UI_LIST);
function strip(r) { var o = {}; Object.keys(r).forEach(function (k) { if (k[0] !== '_') { o[k] = r[k]; } }); return o; }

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
if (CFG) {
  local.idToken = REAL_ID;
  local.clientID = 'b1c2d3e4-0000-4000-8000-123456789abc';
  local['msal.token.keys.' + ID_AUD] = JSON.stringify({ idToken: [HOME + '-signin.costco.com-idtoken-' + ID_AUD + '-' + TENANT + '---'] });
  local[HOME + '-signin.costco.com-idtoken-' + ID_AUD + '-' + TENANT + '---'] = JSON.stringify({
    credentialType: 'IdToken', homeAccountId: HOME, environment: 'signin.costco.com', clientId: ID_AUD, realm: TENANT, secret: REAL_ID
  });
  local['msal.account.keys'] = JSON.stringify([HOME + '-signin.costco.com-' + TENANT]);
  if (CFG.azure) { local.azure_token = AZURE_EXPIRED; }
}
window.localStorage = makeStore(local);
window.sessionStorage = makeStore(session);

/* --- page mocks --- */
var SIGNED_OUT = SCENARIO === 'signedout';
var ORDERS_HREF = 'https://www.costco.com/myaccount/#/app/' + MYACCOUNT_APP + '/ordersandpurchases';
var onOrdersPage = false;
var tabClicks = 0;
window.location = CFG
  ? { pathname: '/myaccount/', hash: '#/app/' + MYACCOUNT_APP + '/accounthome', href: 'https://www.costco.com/myaccount/#/app/' + MYACCOUNT_APP + '/accounthome', hostname: 'www.costco.com' }
  : { pathname: SIGNED_OUT ? '/LogonForm' : '/AccountDetails', hash: '', href: 'https://www.costco.com/AccountDetails', hostname: 'www.costco.com' };
window.document = {
  cookie: 'WC_SESSION=abc; theme=dark',
  body: { innerText: SIGNED_OUT ? 'Sign In / Register  Cart' : 'Account  Cart  Account Details  you@example.com' },
  querySelector: function (sel) { return SIGNED_OUT && sel.indexOf('password') >= 0 ? {} : null; },
  querySelectorAll: function (sel) {
    if (CFG) {
      if (sel.indexOf('tab') >= 0) {
        return !onOrdersPage ? [] : [
          { innerText: 'Online', click: function () {} },
          { innerText: ' Warehouse ', click: function () { tabClicks++; if (CFG.trigger === 'tab') { siteLoad(); } } }
        ];
      }
      if (CFG.ui && sel.indexOf('button') >= 0) { return onOrdersPage ? [UI_JR, UI_DECOY, UI_J1, UI_CLOSE] : []; }
      return [{ href: 'https://www.costco.com/Warehouse', innerText: 'Warehouses' }, { href: ORDERS_HREF, innerText: 'Orders & Purchases' }];
    }
    return [{ href: 'https://www.costco.com/Warehouse' }, { href: 'https://www.costco.com/myaccount/#/app/abc/ordersandpurchases' }];
  }
};
window.URL = window.URL || function (u) {
  var m = /^https?:\/\/([^/]+)(\/[^?#]*)?/.exec(String(u));
  this.hostname = m ? m[1] : 'www.costco.com';
  this.pathname = m ? (m[2] || '/') : '/';
  this.href = m ? String(u) : 'https://www.costco.com/' + String(u);
};
// Short waits run at once; long ones (the importer's 30 s request timeouts) never fire in the harness.
window.setTimeout = function (fn, ms) { if ((ms || 0) < 25000) { Promise.resolve().then(fn); } return 0; };
window.clearTimeout = function () {};
window.PriceTrackBridge = {
  postMessage: function (s) {
    var m = JSON.parse(s);
    messages.push(m);
    if (m.type === 'receipts') { seq.push({ k: 'receipts', n: m.receipts.length }); }
    // attempt2: the Orders page makes its own API call only after the importer starts waiting.
    if (SCENARIO === 'attempt2' && m.type === 'progress' && /Waiting/.test(m.message || '')) {
      window.__cpwCaptured = { headers: { 'costco-x-authorization': 'Bearer ' + CAPTURED_TOKEN, 'costco-x-wcs-clientid': 'late-cid' }, url: 'ecom-api.costco.com', at: Date.now() };
    }
  }
};

/* --- Costco API mock --- */
var FAULT_TEXT = JSON.stringify({ context: { statusMessage: { statusCode: 'APIGATEWAY.BACKEND.FAULT', errorCode: '400',
  descr: 'The backend returned a fault while processing the request for member 111122223333 (pat@example.com). ' + new Array(40).join('Request validation failed. ') } } });
function response(status, body) {
  var text = typeof body === 'string' ? body : JSON.stringify(body);
  return { status: status, ok: status >= 200 && status < 300, text: function () { return Promise.resolve(text); }, clone: function () { return response(status, text); } };
}
function hget(h, name) {
  var keys = Object.keys(h || {});
  for (var i = 0; i < keys.length; i++) { if (keys[i].toLowerCase() === name) { return h[keys[i]]; } }
  return undefined;
}
var R1 = { transactionBarcode: '21000100000002612050001', transactionDate: '2026-12-05', warehouseNumber: 1001, warehouseName: 'MAIN', total: 49.99, totalItemCount: 1,
  itemArray: [{ itemNumber: '1648210', itemDescription01: 'HUGGIES', unit: 1, amount: 49.99 }] };
var R2 = { transactionBarcode: '21000100000002612100002', transactionDate: '2026-12-10', warehouseNumber: 1001, warehouseName: 'MAIN', total: 3.99, totalItemCount: 1 };
var R2_DETAIL = { transactionBarcode: R2.transactionBarcode, itemArray: [{ itemNumber: '782796', itemDescription01: 'KS WATER', unit: 1, amount: 3.99 }] };
var G1 = { transactionBarcode: '31000300000002612110003', receiptType: 'Gas Station', transactionDate: '2026-12-11', totalItemCount: 1 };
var G1_DETAIL = { transactionBarcode: G1.transactionBarcode, itemArray: [{ itemNumber: '300', itemDescription01: 'PREMIUM', unit: 1, amount: 52.4, fuelUnitQuantity: 13.1 }] };
var listCalls = 0;
var listRanges = [];
var seq = [];
var listRejections = 0;
var detailRejections = 0;
var siteCalling = false;

/* The original 8 scenarios: a counter-based mock (refund sub type probes are rejected like the real gateway may). */
function classicServer(body, headers) {
  if (!hget(headers, 'costco-x-authorization')) { return response(401, '{"message":"unauthorized"}'); }
  if (body.variables && body.variables.documentSubType && body.variables.documentSubType !== 'all') { return response(400, FAULT_TEXT); }
  if (body.query.indexOf('$barcode') >= 0) {
    if (body.variables.barcode === G1.transactionBarcode) { return response(200, { data: { receiptsWithCounts: { receipts: [G1_DETAIL] } } }); }
    return response(200, { data: { receiptsWithCounts: { receipts: [R2_DETAIL] } } });
  }
  if (body.query.indexOf('instantSavings') >= 0) {
    return response(200, { errors: [{ message: 'Cannot query field "instantSavings" on type "Receipt".' }], data: null });
  }
  listCalls++;
  return response(200, { data: { receiptsWithCounts: { receipts: listCalls === 1 ? [R1, R2, G1] : listCalls === 2 ? [R1] : [] } } });
}

/* New scenarios: a strict gateway that only accepts the site's own request shape (unless acceptsHardcoded). */
function rangeOf(v) {
  if (CFG.format === 'iso-range') {
    if (v.startDate !== undefined || !v.dateRange) { return null; }
    var a = parseISO(v.dateRange.from), b = parseISO(v.dateRange.to);
    return a && b ? [a, b] : null;
  }
  var re = CFG.format === 'us-unpad' ? /^([1-9]|1[0-2])\/\d{2}\/\d{4}$/ : /^\d{2}\/\d{2}\/\d{4}$/;
  if (!re.test(String(v.startDate)) || !re.test(String(v.endDate))) { return null; }
  return [parseUS(v.startDate), parseUS(v.endDate)];
}
function strictServer(body, headers) {
  if (!hget(headers, 'costco-x-authorization')) { return response(401, '{"message":"unauthorized"}'); }
  if (/getOnlineOrders/.test(body.query || '')) {
    var ov = body.variables || {};
    ordersCalls.push({ vars: ov, site: siteCalling, kasada: hget(headers, 'x-kpsdk-ct') });
    if (!/^\d{4}-\d{2}-\d{2}$/.test(String(ov.startDate)) || !/^\d{4}-\d{2}-\d{2}$/.test(String(ov.endDate))) { return response(400, FAULT_TEXT); }
    var size = ov.pageSize || 2;
    var pageOrders = ORDERS.slice((ov.pageNumber - 1) * size, ov.pageNumber * size);
    return response(200, { data: { getOnlineOrders: [{ pageNumber: ov.pageNumber, pageSize: size, totalNumberOfRecords: ORDERS.length, bcOrders: pageOrders }] } });
  }
  if (!CFG.acceptsHardcoded && hget(headers, 'client-identifier') !== SITE_IDENT) { return response(400, FAULT_TEXT); }
  var v = body.variables || {};
  if (v.barcode !== undefined) {
    if (CFG.detailRejectsSubType && /documentSubType/.test(body.query)) { subtypeRejections++; return response(400, SUBTYPE_FAULT); }
    // The same escaped gateway format for another unknown field: pruning must read it and retry once.
    if (CFG.detailRejectsSubType && /itemIdentifier/.test(body.query)) { itemIdRejections++; return response(400, ITEMID_FAULT); }
    if (CFG.detailRejects && body.query.indexOf(CFG.detailRejects) >= 0) {
      detailRejections++;
      return response(400, SUBTYPE_FAULT.replace('documentSubType', CFG.detailRejects).replace('WarehouseReceiptType', 'WarehouseReceiptItemType'));
    }
    // The site's own detail call carries tokens its page script just made; ours never do.
    if (CFG.detailNeedsSite && !hget(headers, 'x-kpsdk-ct')) { return response(400, FAULT_TEXT); }
    var d = DETAILS[v.barcode];
    return response(200, { data: { receiptsWithCounts: { receipts: d ? [d] : [] } } });
  }
  var pool = DATA;
  if (CFG.listRejects && body.query.indexOf(CFG.listRejects) >= 0) {
    listRejections++;
    return response(400, SUBTYPE_FAULT.replace('documentSubType', CFG.listRejects).replace('WarehouseReceiptType', 'ReceiptItemType'));
  }
  seq.push({ k: 'list', fuel: /fuel|Department/.test(body.query) });
  if (v.documentSubType !== undefined && v.documentSubType !== 'all') {
    if (CFG.refundVariant === 'accept' && v.documentSubType === 'refund') { pool = REFUND_ONLY; } else { return response(400, FAULT_TEXT); }
  }
  if (siteCalling && CFG.siteResponse === 'null') { return response(200, { data: { receiptsWithCounts: { inWarehouse: 0, receipts: null } } }); }
  var range = rangeOf(v);
  if (!range) { return response(400, FAULT_TEXT); }
  if (CFG.rejectOlderThan && range[0].getTime() < daysAgo(CFG.rejectOlderThan).getTime()) { return response(400, FAULT_TEXT); }
  if (CFG.data === 'history') { listRanges.push(range); }
  var list = pool.filter(function (r) { return r._d.getTime() >= range[0].getTime() && r._d.getTime() <= range[1].getTime(); }).map(strip);
  return response(200, { data: { receiptsWithCounts: { inWarehouse: list.length, gasStation: 0, receipts: list } } });
}

function server(url, init, via) {
  init = init || {};
  if (String(url).indexOf('graphql') < 0) { return response(200, '{}'); }
  var body = JSON.parse(init.body);
  var headers = init.headers || {};
  var call = { url: url, headers: headers, query: body.query, operationName: body.operationName, variables: body.variables, credentials: init.credentials, site: siteCalling, via: via };
  calls.push(call);
  var r = CFG ? strictServer(body, headers) : classicServer(body, headers);
  call.status = r.status;
  return r;
}
window.fetch = function (url, init) { return Promise.resolve(server(url, init, 'fetch')); };

function MockXHR() { this.listeners = {}; this.headers = {}; this.status = 0; this.responseText = ''; this.responseType = ''; }
MockXHR.prototype.open = function (method, url) { this.method = method; this.url = url; };
MockXHR.prototype.setRequestHeader = function (k, v) { this.headers[k] = v; };
MockXHR.prototype.addEventListener = function (type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); };
MockXHR.prototype.send = function (body) {
  var self = this;
  var r = server(this.url, { method: this.method, headers: this.headers, body: body }, 'xhr');
  r.text().then(function (t) { self.status = r.status; self.responseText = t; (self.listeners.load || []).forEach(function (fn) { fn.call(self); }); });
};
window.XMLHttpRequest = MockXHR;

/* --- the costco.com Orders page's own requests --- */
var SITE_LIST_QUERY = 'query receiptsWithCounts($startDate: String!, $endDate: String!, $documentType: String!, $documentSubType: String!) { receiptsWithCounts(startDate: $startDate, endDate: $endDate, documentType: $documentType, documentSubType: $documentSubType) { inWarehouse gasStation carWash gasAndCarWash receipts { warehouseName receiptType documentType transactionDateTime transactionDate transactionBarcode transactionType total totalItemCount itemArray { itemNumber itemDescription01 unit amount } } } }';
var SITE_RANGE_QUERY = 'query receiptsWithCounts($dateRange: DateRangeInput!, $documentType: String!) { receiptsWithCounts(dateRange: $dateRange, documentType: $documentType) { receipts { transactionDate transactionBarcode transactionType total totalItemCount itemArray { itemNumber itemDescription01 unit amount } } } }';
var SITE_DETAIL_QUERY = 'query receiptsWithCounts($barcode: String!, $documentType: String!) { receiptsWithCounts(barcode: $barcode, documentType: $documentType) { receipts { transactionBarcode itemArray { itemNumber itemDescription01 itemDescription02 unit amount } } } }';
var SITE_HEADERS = { 'Content-Type': 'application/json', 'Costco-X-Authorization': 'Bearer ' + SITE_TOKEN, 'Costco-X-Wcs-Clientid': 'site-cid',
  'Client-Identifier': SITE_IDENT, 'Costco.Env': 'ecom', 'Costco.Service': 'restOrders' };
var SITE_VARS = null;
function siteVariables() {
  var start = daysAgo(CFG.siteSpan - 1);
  if (CFG.format === 'iso-range') { return { dateRange: { from: iso(start), to: iso(TODAY) }, documentType: 'all' }; }
  var f = CFG.format === 'us-unpad' ? usUnpad : usPad;
  return { startDate: f(start), endDate: f(TODAY), text: 'Last ' + CFG.siteSpan + ' Days', documentType: 'all', documentSubType: 'all' };
}
function siteLoad() {
  SITE_VARS = siteVariables();
  siteCalling = true;
  window.fetch(ENDPOINT, { method: 'POST', headers: SITE_HEADERS,
    body: JSON.stringify({ operationName: 'receiptsWithCounts', query: CFG.format === 'iso-range' ? SITE_RANGE_QUERY : SITE_LIST_QUERY, variables: SITE_VARS }) });
  if (CFG.siteDetail) {
    var x = new XMLHttpRequest();
    x.open('POST', ENDPOINT);
    Object.keys(SITE_HEADERS).forEach(function (k) { x.setRequestHeader(k, SITE_HEADERS[k]); });
    x.send(JSON.stringify({ operationName: 'receiptsWithCounts', query: SITE_DETAIL_QUERY, variables: { barcode: S1.transactionBarcode, documentType: 'warehouse' } }));
  }
  siteCalling = false;
}
/* The Orders page opens a receipt: its own detail request (with its own Kasada-style header). */
function siteOpensReceipt(barcode) {
  if (barcode === 'decoy') { return; }
  siteCalling = true;
  var headers = {};
  Object.keys(SITE_HEADERS).forEach(function (k) { headers[k] = SITE_HEADERS[k]; });
  headers['x-kpsdk-ct'] = 'site-made-token';
  window.fetch(ENDPOINT, { method: 'POST', headers: headers,
    body: JSON.stringify({ operationName: 'receiptsWithCounts', query: SITE_DETAIL_QUERY, variables: { barcode: barcode, documentType: 'warehouse' } }) });
  siteCalling = false;
}
/* Called by the runner when the importer asked to open Orders & Purchases. */
function onNavigate() {
  var nav = messages.filter(function (m) { return m.type === 'navigate'; }).pop();
  window.location.hash = '#/app/' + MYACCOUNT_APP + '/ordersandpurchases';
  window.location.href = nav ? nav.url : ORDERS_HREF;
  onOrdersPage = true;
  if (CFG && CFG.trigger === 'navigate') { siteLoad(); }
}

/* Runs after costco_capture.js is installed: the site's own API call that the capture should record. */
function preImport() {
  if (CFG && CFG.siteOrders) {
    // The Orders page loads its first page of Costco.com orders itself (with its own page-made header).
    siteCalling = true;
    var h = {};
    Object.keys(SITE_HEADERS).forEach(function (k) { h[k] = SITE_HEADERS[k]; });
    h['x-kpsdk-ct'] = 'site-made-token';
    window.fetch(ENDPOINT, { method: 'POST', headers: h,
      body: JSON.stringify({ operationName: 'getOnlineOrders', query: ORDERS_QUERY,
        variables: { startDate: iso(daysAgo(90)), endDate: iso(TODAY), pageNumber: 1, pageSize: 2, warehouseNumber: '847' } }) });
    siteCalling = false;
  }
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
  var diags = messages.filter(function (m) { return m.type === 'diag'; }).map(function (m) { return m.data; });
  var diag = diags[diags.length - 1];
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
    // R2 (item numbers only) and the gas receipt (fuel lines) need details; R1 came with priced lines.
    check(gql.filter(function (c) { return c.query.indexOf('$barcode') >= 0; }).length === 2, 'expected two detail queries (R2 and gas)');
    var gas = receipts.filter(function (r) { return r.transactionBarcode === G1.transactionBarcode; })[0];
    check(gas && gas.itemArray && gas.itemArray[0].fuelUnitQuantity === 13.1, 'gas receipt detail (fuel quantity) missing');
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
  } else if (CFG) {
    newScenarioChecks(check, { done: done, errors: errors, nav: nav, diags: diags, diag: diag, receipts: receipts });
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO + ' (' + calls.length + ' requests, ' + receipts.length + ' receipts)';
}

function newScenarioChecks(check, r) {
  var byBarcode = {};
  r.receipts.forEach(function (x) { byBarcode[x.transactionBarcode] = x; });
  function receipt(src) { return byBarcode[src.transactionBarcode]; }
  function line(rec, desc) { return rec && (rec.itemArray || []).filter(function (it) { return it.itemDescription01 === desc; })[0]; }

  // Privacy: nothing that leaves the page (diagnostics, logs, errors) may carry tokens or personal data.
  var outbound = JSON.stringify(messages.filter(function (m) { return m.type !== 'receipts' && m.type !== 'account'; }));
  [REAL_ID, AZURE_EXPIRED, SITE_TOKEN, 'you@example.com', 'pat@example.com', '111122223333', 'Pat Example', 'WC_SESSION=abc', 'site-cid', SITE_IDENT,
    'b1c2d3e4-0000-4000-8000-123456789abc'].forEach(function (secret) {
    check(outbound.indexOf(secret) < 0, 'outbound messages leaked a secret value (' + secret.slice(0, 12) + '…)');
  });
  check(outbound.indexOf('0f3c9b2a-1111') < 0, 'outbound messages leaked an account id');
  check(window.__cpwImportRunning === false, 'importer did not release its running flag');
  check(r.errors.length === 0, 'unexpected error: ' + JSON.stringify(r.errors).slice(0, 300));
  check(!!r.done, 'no done message');

  var importer = calls.filter(function (c) { return !c.site; });
  var replays = importer.filter(function (c) {
    return (c.query === SITE_LIST_QUERY || c.query === SITE_RANGE_QUERY) && !(c.variables && c.variables.documentSubType === 'refund');
  });

  if (SCENARIO === 'full-history' || SCENARIO === 'full-history-reject') {
    var hmsg = messages.filter(function (m) { return m.type === 'history'; }).pop();
    var rejected = SCENARIO === 'full-history-reject';
    check(!!hmsg && hmsg.complete === true, 'history message missing or not complete: ' + JSON.stringify(hmsg));
    var expectOldest = rejected ? iso(daysAgo(200)) : iso(daysAgo(550));
    check(hmsg && hmsg.oldest === expectOldest, 'oldest date should be ' + expectOldest + ', got ' + (hmsg && hmsg.oldest));
    // The saved receipt (100 days) is neither fetched nor posted again; the rest arrive with details.
    var expect = rejected ? [HIST[0], HIST[2]] : [HIST[0], HIST[2], HIST[3], HIST[4]];
    expect.forEach(function (src) {
      var got = receipt(src);
      check(got && got.itemArray && got.itemArray.length === 1, 'missing or without lines: ' + src.transactionBarcode.slice(-4));
    });
    check(!receipt(HIST[1]), 'a receipt already saved with priced lines was posted again');
    check(!calls.some(function (c) { return c.variables && c.variables.barcode === HIST[1].transactionBarcode; }), 'detail fetched for a saved receipt');
    var gasR = receipt(HIST[2]);
    check(gasR && gasR.receiptType === 'Gas Station' && gasR.itemArray[0].fuelUnitQuantity === 12.5 && gasR.itemArray[0].itemUnitPriceAmount === 3.3, 'gas detail missing');
    // 92-day chunks, the site's MM/DD/YYYY, never older than about 3 years.
    var spans = listRanges.map(function (r) { return dayDiff(r[0], r[1]); });
    check(spans.length >= 3 && spans.slice(0, -1).every(function (d) { return d === 91; }), 'chunks should be 92 days: ' + spans.join(','));
    check(listRanges.every(function (r) { return r[0].getTime() >= daysAgo(3 * 366 + 1).getTime(); }), 'went back more than about 3 years');
    if (!rejected) {
      // Stops after 2 empty chunks past the oldest receipt (550 days ago).
      var last = listRanges[listRanges.length - 1];
      check(dayDiff(last[0], daysAgo(550)) < 3 * 92 && listRanges.length <= 11, 'did not stop after 2 empty chunks: ' + listRanges.length + ' chunks');
    }
    check(messages.some(function (m) { return m.type === 'progress' && /^Importing \d{4}… \d+\/\d+ receipts$/.test(m.message || ''); }), 'no "Importing 2025… n/N receipts" progress');
    check(r.diag.history && r.diag.history.mode === 'full' && r.diag.history.known === 1, 'history diagnostics: ' + JSON.stringify(r.diag.history));
    return;
  }
  if (SCENARIO === 'prune-full') {
    check(listRejections === 1 && detailRejections === 1, 'each rejected field should be pruned once (list ' + listRejections + ', detail ' + detailRejections + ')');
    check(seq.filter(function (e) { return e.k === 'list'; }).every(function (e) { return !e.fuel; }), 'a list query asked for fuel or department fields');
    var firstReceipts = seq.map(function (e) { return e.k; }).indexOf('receipts');
    var secondList = seq.map(function (e, i) { return e.k === 'list' ? i : -1; }).filter(function (i) { return i >= 0; })[1];
    check(firstReceipts >= 0 && secondList !== undefined && firstReceipts < secondList, 'receipts should be posted within the first chunk: ' + JSON.stringify(seq.slice(0, 6)));
    [HIST[0], HIST[2], HIST[3], HIST[4]].forEach(function (src) {
      var got = receipt(src);
      check(got && got.itemArray && got.itemArray.length === 1, 'missing lines after details: ' + src.transactionBarcode.slice(-4));
    });
    var lives = messages.filter(function (m) { return m.type === 'live'; }).map(function (m) { return m.data; });
    var lastLive = lives[lives.length - 1];
    check(lives.length >= 2 && lastLive.state === 'finished' && lastLive.mode === 'full' && lastLive.listed >= 4 && lastLive.details >= 4,
      'live snapshot wrong: ' + JSON.stringify(lastLive));
    check(lives.some(function (l) { return l.lastLog.some(function (x) { return /dropped a field/.test(x.m); }); }), 'live snapshot should carry the recent log lines');
    check(messages.some(function (m) { return m.type === 'progress' && /^Finding receipts\u2026 /.test(m.message || ''); }), 'no "Finding receipts… 2026 Oct–Dec" progress');
    return;
  }
  if (SCENARIO === 'online-orders') {
    var online = r.receipts.filter(function (x) { return x.channel === 'online'; });
    check(online.length === 3, 'expected 3 Costco.com orders, got ' + online.length);
    var o2 = online.filter(function (x) { return x.transactionBarcode === 'online-7001002'; })[0];
    check(o2 && o2.itemArray.length === 1 && o2.itemArray[0].amount === 19.99 && o2.warehouseName === 'Costco.com (Online)', 'order lines wrong (cancelled line must be dropped)');
    var o1 = online.filter(function (x) { return x.transactionBarcode === 'online-7001001'; })[0];
    check(o1 && o1.itemArray[0].unit === 2 && o1.itemArray[0].amount === 59.98 && o1.transactionDate === iso(daysAgo(3)), 'order mapping wrong');
    var replays = ordersCalls.filter(function (c) { return !c.site; });
    check(replays.length >= 1 && replays.every(function (c) { return c.vars.pageSize === 2 && c.vars.warehouseNumber === '847' && /^\d{4}-\d{2}-\d{2}$/.test(c.vars.startDate); }),
      'order replay should keep the site variables and YYYY-MM-DD dates: ' + JSON.stringify(replays.map(function (c) { return c.vars; })));
    check(replays.some(function (c) { return c.vars.pageNumber === 2; }), 'order page 2 not replayed');
    check(r.diag.online && r.diag.online.passive === 2 && r.diag.online.orders === 3, 'online diagnostics: ' + JSON.stringify(r.diag.online));
    return;
  }
  if (SCENARIO === 'ui-detail') {
    var ujr = receipt(JR);
    var uj1 = receipt(J1);
    check(r.nav && r.diags[0] && r.diags[0].trail.some(function (t) { return t.s === 'navigate' && /details/.test(t.d || ''); }),
      'attempt 1 should open the Orders page for receipt details');
    check(ujr && line(ujr, 'JS JEAN') && line(ujr, 'JS JEAN').amount === 4.00, 'refund detail not read from the opened receipt');
    check(uj1 && line(uj1, 'JS JEAN') && line(uj1, 'JS JEAN').amount === 17.99, 'sales detail not read from the opened receipt');
    check(uiClicks.join(',') === [JR.transactionBarcode, J1.transactionBarcode].join(','), 'expected refund first, then the sale, never the decoy: ' + uiClicks.join(','));
    check(closeClicks >= 2, 'receipt not closed after reading');
    check(!importer.some(function (c) { return Object.keys(c.headers || {}).some(function (k) { return /^x-kpsdk/i.test(k); }); }), 'the importer sent a Kasada header');
    check(r.diag.uiDetail && r.diag.uiDetail.filled === 2 && r.diag.uiDetail.stopped === null, 'ui detail diagnostics: ' + JSON.stringify(r.diag.uiDetail));
    check(r.done && r.done.detailFailures === 0, 'detail failures: ' + (r.done && r.done.detailFailures));
    return;
  }
  if (SCENARIO === 'detail400-refund') {
    var jr = receipt(JR);
    var j1 = receipt(J1);
    check(jr && line(jr, 'JS JEAN') && line(jr, 'JS JEAN').amount === 4.00, 'refund detail (+4.00 JS JEAN) not read after dropping documentSubType');
    check(j1 && line(j1, 'JS JEAN') && line(j1, 'JS JEAN').amount === 17.99, 'sales detail not read');
    check(r.receipts[0] && r.receipts[0].transactionBarcode === JR.transactionBarcode, 'refund receipts should be read first');
    check(subtypeRejections === 0, 'the detail query still asks for documentSubType (' + subtypeRejections + ')');
    check(itemIdRejections === 1, 'escaped "Cannot query field" not pruned and retried exactly once (' + itemIdRejections + ')');
    check(!calls.some(function (c) { return c.variables && c.variables.documentSubType === 'refund'; }), 'the invalid all/refund request was sent');
    check(r.done && r.done.detailFailures === 0, 'detail failures: ' + (r.done && r.done.detailFailures));
    return;
  }
  if (SCENARIO === 'refunds') {
    check(r.diag.strategies.indexOf('hardcoded') >= 0, 'expected the hardcoded strategy to import refunds');
    var rf1 = receipt(RF1);
    check(rf1 && rf1.total === -24.99 && rf1.transactionType === 'Refund', 'refund receipt RF1 missing or changed');
    check(line(rf1, 'BLENDER') && line(rf1, 'BLENDER').amount === -24.99 && line(rf1, 'BLENDER').unit === -1, 'return line missing or changed');
    var pa = line(receipt(PA1), 'PRICE ADJ');
    check(pa && pa.amount === -4.00 && pa.itemDescription02 === 'HUGGIES' && pa.itemNumber === '1648210', 'PRICE ADJ line missing or changed');
    var pa2 = line(receipt(PA2), 'P/A KS WATER');
    check(pa2 && pa2.amount === -3.00, 'P/A line missing or changed');
    var amb = receipt(AMB1);
    check(amb && amb.itemArray.length === 3, 'ambiguous receipt lines dropped');
    check(line(amb, 'ADJ') && line(amb, 'ADJ').amount === -2.00, 'ADJ line missing or changed');
    check(line(amb, '/5555555') && line(amb, '/5555555').amount === -1.50, 'ambiguous negative line missing or changed');
    var gas = receipt(RF2);
    check(gas && gas.total === -10.00 && line(gas, 'UNLEADED').amount === -10.00, 'gas refund dropped (NON_MERCH must not drop receipts)');
    var rf3 = receipt(RF3);
    check(rf3 && rf3.total === -15.00 && rf3.transactionType === 'Refund', 'refund detail overwrote the refund identity');
    check(line(rf3, 'KS BATTERIES') && line(rf3, 'KS BATTERIES').amount === -15.00, 'refund detail lines missing');
    // 2.3.4: no extra refund request (all/refund is invalid); refunds come back in the all/all list.
    check(!calls.some(function (c) { return c.variables && c.variables.documentSubType === 'refund'; }), 'the invalid all/refund request was sent');
    check(r.receipts.length === 6, 'expected 6 receipts, got ' + r.receipts.length);
    return;
  }

  // Every capture scenario starts with the field failure: storage token found, our request gets a 400 gateway fault.
  var first = r.diags[0];
  check(r.nav && r.nav.url === ORDERS_HREF, 'expected navigation to the Orders link from the page DOM, got ' + (r.nav && r.nav.url));
  check(first && first.attempt === 1 && first.strategies.indexOf('storage') >= 0 && first.strategies.indexOf('hardcoded') >= 0 && first.strategies.indexOf('navigate') >= 0,
    'attempt 1 trail should be storage, hardcoded, navigate: ' + JSON.stringify(first && first.strategies));
  check(first && first.tokenKey === 'localStorage:idToken', 'token key name not reported: ' + (first && first.tokenKey));
  var ge = first && first.gatewayErrors[0];
  check(ge && ge.status === 400 && ge.statusCode === 'APIGATEWAY.BACKEND.FAULT' && ge.descr.length > 160 && ge.descr.length <= 500 && /backend returned a fault/.test(ge.descr),
    'gateway descr not captured (first 500 chars): ' + JSON.stringify(ge).slice(0, 200));
  check(first && first.request && first.request.variableNames.indexOf('startDate') >= 0 && !!first.request.dateFormat && first.request.headerNames.indexOf('Costco-X-Authorization') >= 0,
    'our request shape not described: ' + JSON.stringify(first && first.request));
  check(first && first.storage.some(function (e) { return e.msal && e.jwt; }), 'MSAL IdToken entry not flagged');
  if (CFG.azure) {
    check(first && first.storage.some(function (e) { return e.key === 'azure_token' && e.expired && e.aud === MYACCOUNT_APP; }), 'expired azure_token not flagged');
  } else {
    check(first && !first.storage.some(function (e) { return e.key === 'azure_token'; }), 'friend shape should have no azure_token');
  }
  check(r.diag.attempt === 2 && r.diag.strategies.indexOf('wait-capture') >= 0, 'attempt 2 should wait for the site');
  var cap = r.diag.capture;
  check(cap && cap.operations.indexOf('receiptsWithCounts') >= 0 && cap.sites.some(function (s) { return s.headerNames.indexOf('costco-x-authorization') >= 0 && !!s.dateFormat; }),
    'captured site request not described: ' + JSON.stringify(cap).slice(0, 300));

  // All shop receipts reach the bridge, details filled, refund intact.
  [S1, S2, RF1, OLD1].forEach(function (src) { check(!!receipt(src), 'missing receipt ' + src.transactionBarcode.slice(-4)); });
  check(r.receipts.length === 4, 'expected 4 receipts, got ' + r.receipts.length);
  var s2 = receipt(S2);
  check(line(s2, 'KS WATER') && line(s2, 'KS WATER').amount === 3.99, 'S2 item details not filled');
  var rf = receipt(RF1);
  check(rf && rf.total === -24.99 && line(rf, 'BLENDER') && line(rf, 'BLENDER').amount === -24.99, 'refund receipt changed');

  // Replays keep the site's variable names, other values, headers and token; only the dates change.
  var siteKeys = Object.keys(SITE_VARS).sort().join(',');
  replays.forEach(function (c) {
    check(Object.keys(c.variables).sort().join(',') === siteKeys, 'replay changed variable names: ' + Object.keys(c.variables).join(','));
    check(hget(c.headers, 'costco-x-authorization') === 'Bearer ' + SITE_TOKEN, 'replay did not use the site token');
    check(hget(c.headers, 'client-identifier') === SITE_IDENT, 'replay did not keep the site headers');
    Object.keys(SITE_VARS).forEach(function (k) {
      if (!/date/i.test(k)) { check(JSON.stringify(c.variables[k]) === JSON.stringify(SITE_VARS[k]), 'replay changed non-date variable ' + k); }
    });
  });
  check(!importer.some(function (c) { return c.status === 200 && hget(c.headers, 'costco-x-authorization') === 'Bearer ' + REAL_ID && c.query === SITE_LIST_QUERY; }),
    'replay used the storage token instead of the site token');

  if (SCENARIO === 'gateway400-passive' || SCENARIO === 'friend-no-azure') {
    check(r.diag.siteReceiptsSeen === true && cap.receiptResponse === true, 'site response with receipts not reported');
    check(r.diag.trail.some(function (t) { return t.s === 'passive' && t.r === 'ok'; }), 'passive import did not succeed: ' + JSON.stringify(r.diag.trail));
    check(/passive/.test((r.done || {}).strategy || ''), 'done.strategy should mention passive: ' + (r.done || {}).strategy);
    // OLD1 is older than what the site loaded: it must come from a replay before the site's start date.
    check(replays.length > 0 && replays.every(function (c) { return c.status !== 200 || parseUS(c.variables.endDate).getTime() < parseUS(SITE_VARS.startDate).getTime(); }),
      'replay after passive should only page back before the site\'s range');
  }
  if (SCENARIO === 'gateway400-passive') {
    var det = importer.filter(function (c) { return c.query === SITE_DETAIL_QUERY; });
    check(det.length === 1 && det[0].variables.barcode === S2.transactionBarcode && det[0].variables.documentType === 'warehouse' &&
      hget(det[0].headers, 'costco-x-authorization') === 'Bearer ' + SITE_TOKEN, 'detail should replay the site\'s own detail request (barcode only changed)');
    check(cap.sites.some(function (s) { return s.via === 'xhr'; }), 'XHR request not captured');
  }
  if (SCENARIO === 'friend-no-azure') {
    check(tabClicks >= 1 && r.diag.trail.some(function (t) { return t.s === 'warehouse-tab'; }), 'Warehouse tab was not opened');
  }
  if (SCENARIO !== 'gateway400-passive' && SCENARIO !== 'friend-no-azure') {
    check(r.diag.trail.some(function (t) { return t.s === 'replay' && t.r === 'ok'; }), 'replay did not succeed: ' + JSON.stringify(r.diag.trail));
    check((r.done || {}).strategy === 'replay', 'done.strategy should be replay: ' + (r.done || {}).strategy);
    check(r.diag.siteReceiptsSeen === false, 'site response had no receipts');
    var ok = replays.filter(function (c) { return c.status === 200; });
    check(ok.length >= 3, 'expected several replay pages, got ' + ok.length);
    // The site's chunk size is kept (except the last, clipped page).
    var spans = ok.map(function (c) {
      var v = c.variables;
      return CFG.format === 'iso-range' ? dayDiff(parseISO(v.dateRange.from), parseISO(v.dateRange.to)) : dayDiff(parseUS(v.startDate), parseUS(v.endDate));
    });
    check(spans.slice(0, -1).every(function (s) { return s === CFG.siteSpan - 1; }), 'replay chunk size changed: ' + spans.join(','));
  }
  if (SCENARIO === 'gateway400-replay') {
    var hdet = importer.filter(function (c) { return c.query && c.query.indexOf('$barcode') >= 0 && c.status === 200; });
    check(hdet.length === 1 && hdet[0].headers['Costco-X-Authorization'] === 'Bearer ' + SITE_TOKEN && hdet[0].headers['Client-Identifier'] === SITE_IDENT,
      'detail without a captured detail request should use our query with the site token and headers');
  }
  if (SCENARIO === 'replay-daterange-iso') {
    check(replays.every(function (c) { return c.variables.startDate === undefined && /^\d{4}-\d{2}-\d{2}$/.test(c.variables.dateRange.from) && /^\d{4}-\d{2}-\d{2}$/.test(c.variables.dateRange.to); }),
      'dateRange object / ISO format not preserved');
    check(r.diag.replay && r.diag.replay.dateFormat === 'YYYY-MM-DD' && r.diag.replay.dateVariables.join(',') === 'dateRange.from,dateRange.to', 'replay diagnostics wrong: ' + JSON.stringify(r.diag.replay));
  }
  if (SCENARIO === 'replay-us-unpadded') {
    var good = replays.filter(function (c) { return c.status === 200; });
    check(good.every(function (c) { return /^([1-9]|1[0-2])\/\d{2}\/\d{4}$/.test(c.variables.startDate) && /^([1-9]|1[0-2])\/\d{2}\/\d{4}$/.test(c.variables.endDate); }), 'M/DD/YYYY not preserved');
    check(good.some(function (c) { return /^[1-9]\//.test(c.variables.startDate); }), 'no single-digit month was replayed');
    check(r.diag.replay && /^M\/DD\/YYYY/.test(r.diag.replay.dateFormat), 'replay format not reported: ' + JSON.stringify(r.diag.replay));
  }
}
