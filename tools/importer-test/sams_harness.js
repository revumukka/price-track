/* Mock samsclub.com pages for assets/sams_capture.js, sams_receipts.js and sams_prices.js.
 * Run on macOS with: swift tools/importer-test/run.swift. The runner sets SCENARIO first.
 * All data below is synthetic. */
var window = globalThis;
var messages = [];
var calls = [];
var ORIGIN = 'https://www.samsclub.com';

/* Short waits run at once; long ones (30 s request timeouts) never fire in the harness. */
window.setTimeout = function (fn, ms) { if ((ms || 0) < 25000) { Promise.resolve().then(fn); } return 0; };
window.clearTimeout = function () {};
window.URL = function (u) {
  var m = /^https?:\/\/([^/?#]+)([^?#]*)/.exec(String(u));
  this.hostname = m ? m[1] : 'www.samsclub.com';
  this.pathname = m ? (m[2] || '/') : '/';
  this.href = m ? String(u) : ORIGIN + '/' + String(u).replace(/^\//, '');
};
window.history = {
  back: function () {},
  pushState: function (st, title, url) { if (url) { go(String(url).replace(ORIGIN, '')); } },
  replaceState: function (st, title, url) { if (url) { go(String(url).replace(ORIGIN, '')); } }
};

function dayStart(d) { return new Date(d.getFullYear(), d.getMonth(), d.getDate()); }
var TODAY = dayStart(new Date());
function daysAgo(n) { return new Date(TODAY.getFullYear(), TODAY.getMonth(), TODAY.getDate() - n); }
function p2(n) { return (n < 10 ? '0' : '') + n; }
function iso(d) { return d.getFullYear() + '-' + p2(d.getMonth() + 1) + '-' + p2(d.getDate()); }
var MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
function wordDate(d) { return MONTH_NAMES[d.getMonth()] + ' ' + d.getDate() + ', ' + d.getFullYear(); }

var CFG = {
  'sams-passive': { start: 'home', mode: 'full' },
  'sams-replay': { start: 'history', mode: 'full' },
  'sams-dom': { start: 'history', mode: 'full' },
  'sams-challenge': { start: 'history', mode: 'incremental' },
  'sams-challenge-start': { start: 'challenge', mode: 'incremental' },
  'sams-signedout': { start: 'signedout', mode: 'incremental' },
  /* 2.6.1: samsclub.com is a single-page app: Purchase History opens by a client-side route (no page load). */
  'sams-spa': { start: 'home', mode: 'full', spa: true },
  /* 2.6.1: a hidden, zero-size bot-check container sits on every normal page: not a human check. */
  'sams-hidden-px': { start: 'history', mode: 'full', hiddenPx: true },
  /* 2.6.1: the importer fails before it starts: the app still hears about it. */
  'sams-script-error': { start: 'home', mode: 'incremental', brokenLocation: true },
  /* 2.6.2: one year filter fails: the history must not be marked complete. */
  'sams-filter-error': { start: 'home', mode: 'full', spa: true, failYear: 'year-1' },
  /* 2.6.5: the list has no prices; the importer opens an order page (full load), reads the site's detail call, repeats it for the rest. */
  'sams-detail-nav': { start: 'home', mode: 'full', spa: true, unpricedList: true },
  /* 2.6.7: incremental sync, the list shows nothing; 2 saved trips still wait for prices; their order pages are server-rendered (__NEXT_DATA__). */
  'sams-pending-incremental': { start: 'home', mode: 'incremental', spa: true, emptyList: true, nextData: true },
  /* 2.6.7: the order page loads its items with getContentLayoutModules; replayed for the others with the order id swapped. */
  'sams-detail-modules': { start: 'home', mode: 'full', spa: true, unpricedList: true, modules: true },
  /* 2.6.7: no structured prices on the order page: its "View receipt" image goes to the app for OCR. */
  'sams-receipt-image': { start: 'home', mode: 'incremental', spa: true, emptyList: true, receiptImage: true },
  /* 2.6.10: no data and no item rows on the order page: its main text goes to the app, which parses it and answers. */
  'sams-page-text': { start: 'home', mode: 'incremental', spa: true, emptyList: true, pageText: true }
}[SCENARIO] || { start: 'home', mode: 'incremental' };
var IMPORT_MODE = CFG.mode;
var MEMBER = '1010101010101010';
var SECRET_NAME = 'Pat Example';

/* --- synthetic orders --- */
function line(n, desc, qty, price) { return { itemNumber: String(980100000 + n), description: desc, quantity: qty, unitPrice: price }; }
var O = [
  { orderId: 'S4100000001', orderDate: iso(daysAgo(3)), orderType: 'IN_CLUB', clubNumber: '4701', total: 27.94, membershipNumber: MEMBER },
  { orderId: 'S4100000002', orderDate: iso(daysAgo(40)), orderType: 'IN_CLUB', clubNumber: '4701', total: 9.98 },
  { orderId: 'S4100000003', orderDate: iso(daysAgo(200)), orderType: 'IN_CLUB', clubNumber: '4701', total: 5.00 },
  { orderId: 'S4100000004', orderDate: iso(daysAgo(500)), orderType: 'IN_CLUB', clubNumber: '4701', total: 12.50 }
];
var ON1 = { orderId: 'W5200000001', orderDate: iso(daysAgo(10)), total: 19.98 };
var LINES = {
  S4100000001: [line(1, 'SAMPLE ALMONDS', 1, 14.98), { itemNumber: '980100001', description: 'INSTANT SAVINGS', amount: -3.00 }, line(2, 'SAMPLE TOWELS', 1, 15.96)],
  S4100000002: [line(3, 'SAMPLE COFFEE', 1, 9.98)],
  S4100000003: [line(4, 'SAMPLE RICE', 1, 5.00)],
  S4100000004: [line(5, 'SAMPLE SOAP', 2, 6.25)],
  W5200000001: [line(6, 'SAMPLE LAMP', 1, 19.98)]
};
function withLines(o) { var c = JSON.parse(JSON.stringify(o)); c.items = LINES[o.orderId]; return c; }
var IMPORT_KNOWN = SCENARIO === 'sams-passive' ? ['S4100000003'] : [];
/* Purchase history the way samsclub.com's PurchaseHistoryV3 GraphQL answers (keys guessed, values synthetic). */
var ORCH_PATH = '/orchestra/cph/graphql/PurchaseHistoryV3/';
function orch(n, days, items) {
  return { id: '2000123400' + n, displayId: '2000-1234-000' + n, orderDate: iso(daysAgo(days)), type: 'IN_CLUB', store: { id: '4701', name: 'SAMPLE CLUB' },
    priceDetails: { grandTotal: { value: 9.99 * n, displayValue: '$' + (9.99 * n).toFixed(2) } },
    groups: [{ status: { text: 'Purchased' }, items: items.map(function (it) { return { id: 'g' + it[0], name: it[1], quantity: 1, itemNumber: String(980700000 + it[0]), priceInfo: { linePrice: { value: it[2] } } }; }) }] };
}
function kind(o, k, days) { o._kind = k; o._days = days; if (k !== 'in-club') { delete o.type; } return o; }
var ORCH = [kind(orch(1, 2, [[1, 'SAMPLE BREAD', 3.98]]), 'in-club', 2), kind(orch(2, 30, [[2, 'SAMPLE EGGS', 5.48], [3, 'SAMPLE MILK', 4.12]]), 'in-club', 30),
  kind(orch(3, 300, [[4, 'SAMPLE TENT', 99.0]]), 'online', 300), kind(orch(4, 400, [[5, 'UNLEADED', 36.24]]), 'fuel', 400), kind(orch(5, 500, [[6, 'SAMPLE CHAIR', 45.0]]), 'in-club', 500)];
function dayDiffOrch(o) { return o._days; }
var DETAIL_OP = '/orchestra/cph/graphql/getOrderDetails/';
var MODULES_OP = '/orchestra/orders/graphql/getContentLayoutModules/';
var NEXT_DATA = null;
var IMPORT_STATE = CFG.emptyList ? { pending: [1, 2].map(function (n) { return { id: '2000-1234-000' + n, ids: { displayId: '2000-1234-000' + n, id: '2000123400' + n }, tries: 1 }; }) } : {};
function fullOrder(id) {
  var src = ORCH.filter(function (o) { return o.id === id; })[0];
  if (!src) { return null; }
  var c = JSON.parse(JSON.stringify(src)); delete c._kind; delete c._days;
  return c;
}
/* The list's item shape (no prices, no Sam's item number; in-club items may have no catalog id). */
function listForm(o) {
  o.groups.forEach(function (g) {
    g.items = g.items.map(function (it, i) {
      return { id: it.id, uniqueId: 'u' + it.id, offerId: null, usItemId: i === 0 && o._first !== false ? null : String(55500000 + +it.itemNumber.slice(-2)),
        salesUnitType: 'EACH', quantity: it.quantity, imageInfo: { thumbnailUrl: 'https://example.com/i.png' }, name: it.name, isUnavailable: false, statusCode: 'PURCHASED' };
    });
  });
  return o;
}
function siteOrderDetail(id) {
  siteCalling = true;
  window.fetch(ORIGIN + DETAIL_OP + 'f9e8d7?variables=' + encodeURIComponent(JSON.stringify({ orderId: id, includeTax: true })), { method: 'GET', credentials: 'include',
    headers: { authorization: 'Bearer synthetic-site-token', 'x-apollo-operation-name': 'getOrderDetails' } });
  siteCalling = false;
}
function siteOrchestra() {
  siteCalling = true;
  var vars = { input: { cursor: null, filterIds: [] } };
  window.fetch(ORIGIN + ORCH_PATH + 'a1b2c3d4e5?variables=' + encodeURIComponent(JSON.stringify(vars)), { method: 'GET', credentials: 'include',
    headers: { authorization: 'Bearer synthetic-site-token', 'x-apollo-operation-name': 'PurchaseHistoryV3', 'x-o-correlation-id': 'corr-1', 'x-o-platform': 'rweb' } });
  siteCalling = false;
}

/* --- responses and the server --- */
function response(status, body) {
  var text = typeof body === 'string' ? body : JSON.stringify(body);
  return { status: status, ok: status >= 200 && status < 300, text: function () { return Promise.resolve(text); }, clone: function () { return response(status, text); } };
}
var siteCalling = false;
var challengeAt = -1;
var LIST_PATH = '/api/purchase-history/v2/list';
var DETAIL_PATH = '/api/purchase-history/v2/orders/';
function query(url) {
  var out = {};
  (String(url).split('?')[1] || '').split('&').forEach(function (p) { if (p) { var kv = p.split('='); out[kv[0]] = decodeURIComponent(kv[1] || ''); } });
  return out;
}
function server(url, init) {
  init = init || {};
  var headers = init.headers || {};
  var call = { url: String(url), method: init.method || 'GET', headers: headers, body: init.body || null, site: siteCalling, at: messages.length };
  calls.push(call);
  if (challengeAt >= 0 && !siteCalling) { return response(403, { appId: 'PXsynthetic', blockScript: '/px/captcha.js' }); }
  if (String(url).indexOf(LIST_PATH) >= 0) {
    var q = query(url);
    var page = +q.page || 1;
    var size = +q.limit || 3;
    var pool = q.channel === 'online' ? [ON1] : O;
    var bare = SCENARIO === 'sams-replay';
    return response(200, { payload: { orders: pool.slice((page - 1) * size, page * size).map(function (o) { return bare ? withLines(o) : o; }), page: page } });
  }
  if (String(url).indexOf(DETAIL_PATH) >= 0) {
    var id = String(url).split(DETAIL_PATH)[1].split('?')[0];
    if (SCENARIO === 'sams-challenge' && id === 'S4100000002' && !siteCalling) {
      challengeAt = messages.length;
      PAGE.challenge = true;
      return response(403, { appId: 'PXsynthetic', blockScript: '/px/captcha.js' });
    }
    var src = O.concat([ON1]).filter(function (o) { return o.orderId === id; })[0];
    return response(200, { payload: { order: src ? { orderId: id, items: LINES[id] } : null } });
  }
  if (String(url).indexOf(ORCH_PATH) >= 0) {
    var vars = JSON.parse(query(url).variables || '{}');
    var input = vars.input || {};
    var f = (input.filterIds || [])[0] || 'all';
    if (CFG.failYear && f === CFG.failYear && !siteCalling) { return response(500, '{"errors":[{"message":"internal"}]}'); }
    var pool = CFG.emptyList ? [] : ORCH.filter(function (o) {
      var age = dayDiffOrch(o);
      if (f === 'all') { return true; }
      var y = /^year-(\d)$/.exec(f);
      if (y) { return age >= +y[1] * 365 && age < (+y[1] + 1) * 365; }
      return o._kind === f;
    });
    var start = input.cursor ? +String(input.cursor).slice(1) : 0;
    var size = input.limit || 2;
    var next = start + size < pool.length ? 'c' + (start + size) : null;
    return response(200, { data: { purchaseHistory: { activeGroupsCount: 0, searchType: 'ALL', banners: [],
      filterGroups: [
        { label: 'By date', singleChoiceFilters: [{ id: 'all', label: 'All' }, { id: 'year-0', label: String(TODAY.getFullYear()) }, { id: 'year-1', label: String(TODAY.getFullYear() - 1) }] },
        { label: 'Returns', singleChoiceFilters: [{ id: 'returned', label: 'Returned' }] },
        { label: 'In Club', singleChoiceFilters: [{ id: 'in-club', label: 'In Club' }] },
        { label: 'Online', singleChoiceFilters: [{ id: 'online', label: 'Online' }] },
        { label: 'Fuel', singleChoiceFilters: [{ id: 'fuel', label: 'Fuel' }] }],
      pageInfo: { nextPageCursor: next, prevPageCursor: null }, orders: pool.slice(start, start + size).map(function (o) { var c = JSON.parse(JSON.stringify(o)); delete c._kind; delete c._days; return CFG.unpricedList ? listForm(c) : c; }),
      searchInfo: { term: null } } } });
  }
  if (String(url).indexOf(MODULES_OP) >= 0) {
    var mv = JSON.parse(query(url).variables || '{}');
    var inner = mv.p13n && mv.p13n.userReqInfo && mv.p13n.userReqInfo.orders[0].orderId;
    if (inner !== mv.orderId) { return response(400, '{"errors":[{"message":"mismatch"}]}'); }
    return response(200, { data: { contentLayout: { modules: [{ name: 'Banner', configs: { title: 'Hi' } }, { name: 'OrderItems', configs: { orderDetails: fullOrder(mv.orderId) } }] } } });
  }
  if (String(url).indexOf(DETAIL_OP) >= 0) {
    var dv = JSON.parse(query(url).variables || '{}');
    var src2 = ORCH.filter(function (o) { return o.id === dv.orderId; })[0];
    if (!src2) { return response(200, { data: { order: null } }); }
    var full = JSON.parse(JSON.stringify(src2)); delete full._kind; delete full._days;
    return response(200, { data: { order: full } });
  }
  if (String(url).indexOf('/api/graphql') >= 0) {
    var body = JSON.parse(init.body || '{}');
    var input = body.variables && body.variables.input || {};
    var trips = O.concat([ON1]).map(withLines);
    var n = input.pageSize || 2;
    return response(200, { data: { purchaseHistory: { trips: trips.slice((input.pageNumber - 1) * n, input.pageNumber * n) } } });
  }
  if (String(url).indexOf('/api/node/vivaldi/browse/products/') >= 0) {
    return response(200, { payload: { products: [{ itemNumber: '980500001', productName: 'Sample Coffee', price: { finalPrice: { amount: 17.98 } },
      promotions: { instantSavings: { amount: 4.00, endDate: iso(daysAgo(-8)) } } }] } });
  }
  if (String(url).indexOf('/receipt/') >= 0) {
    var bytes = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3]);
    return { status: 200, ok: true, headers: { get: function () { return 'image/png'; } }, arrayBuffer: function () { return Promise.resolve(bytes.buffer); },
      text: function () { return Promise.resolve(''); }, clone: function () { return this; } };
  }
  if (/signin|login/.test(String(url))) { return response(200, '{"price": 1, "x": "980500001", "password": "never"}'); }
  return response(200, '<html></html>');
}
window.fetch = function (url, init) { return Promise.resolve(server(url, init)); };
function MockXHR() { this.listeners = {}; this.headers = {}; this.status = 0; this.responseText = ''; this.responseType = ''; }
MockXHR.prototype.open = function (method, url) { this.method = method; this.url = url; };
MockXHR.prototype.setRequestHeader = function (k, v) { this.headers[k] = v; };
MockXHR.prototype.addEventListener = function (type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); };
MockXHR.prototype.send = function (body) {
  var self = this;
  var r = server(this.url, { method: this.method, headers: this.headers, body: body });
  r.text().then(function (t) { self.status = r.status; self.responseText = t; (self.listeners.load || []).forEach(function (fn) { fn.call(self); }); });
};
window.XMLHttpRequest = MockXHR;
window.PriceTrackBridge = { postMessage: function (s) {
  var m = JSON.parse(s);
  messages.push(m);
  // The app's answers (it parses page text and photographs pages itself).
  if (m.type === 'pageText' && CFG.pageText) { window.__ptSamsTextResult = window.__ptSamsTextResult || {}; window.__ptSamsTextResult[m.trip] = { lines: 3, sum: true }; }
  if (m.type === 'renderRequest') { window.__ptSamsRenderDone = window.__ptSamsRenderDone || {}; window.__ptSamsRenderDone[m.trip] = 2; }
} };
var ORDER_PAGE_TEXT = 'Order details\nMember\'s Mark Paper Towels\nQty 2\n$17.96\nSample Chicken\nQty 1\n$4.99\nSubtotal $22.95\nTax $0.40\nTotal $23.35';

/* --- the page --- */
var PAGE = { kind: CFG.start, tab: '', open: null, shown: 2, challenge: CFG.start === 'challenge' };
var HISTORY_LINK = ORIGIN + '/account/history-of-purchases';
function el(text, onClick, extra) {
  var e = { innerText: text, getClientRects: function () { return [1]; }, getAttribute: function (n) { return extra && extra[n] || null; },
    click: onClick || function () {}, scrollIntoView: function () {} };
  Object.keys(extra || {}).forEach(function (k) { e[k] = extra[k]; });
  return e;
}
var MENU = [el('Club Locator', null, { href: ORIGIN + '/locator' }), el('Purchase History', null, { href: HISTORY_LINK }), el('Help', null, { href: ORIGIN + '/help' })];
function siteList(channel) {
  siteCalling = true;
  var h = { Accept: 'application/json', 'x-px-authorization': 'px-made-by-page', 'x-o-correlation': 'abc' };
  window.fetch(ORIGIN + LIST_PATH + '?page=1&limit=3&channel=' + channel, { method: 'GET', headers: h, credentials: 'include' });
  siteCalling = false;
}
function siteDetail(id) {
  siteCalling = true;
  var x = new XMLHttpRequest();
  x.open('GET', ORIGIN + DETAIL_PATH + id + '?include=items');
  x.setRequestHeader('Accept', 'application/json');
  x.setRequestHeader('x-px-authorization', 'px-made-by-page');
  x.send(null);
  siteCalling = false;
}
var TABS = [el('In-Club', function () { PAGE.tab = 'club'; if (SCENARIO === 'sams-passive') { siteList('club'); } }),
  el('Online', function () { PAGE.tab = 'online'; if (SCENARIO === 'sams-passive') { siteList('online'); } })];

/* The rendered list (DOM scenario): rows with a date, a total and "View details". */
var LIST_EL = { innerText: '', parentElement: null, contains: function () { return true; } };
var DOM_ROWS = O.slice(0, 3).map(function (o) {
  var row = { parentElement: LIST_EL, contains: function (b) { return b === row.button; } };
  row.innerText = 'In-Club purchase ' + wordDate(new Date(o.orderDate.replace(/-/g, '/'))) + ' SAMPLE CLUB $' + o.total.toFixed(2) + ' View details';
  row.button = el('View details', function () { PAGE.open = o.orderId; });
  row.button.parentElement = row;
  row.order = o;
  return row;
});
var RECEIPT_LINK = el('View receipt', null, { href: ORIGIN + '/receipt/abc123.png' });
var CLOSE = el('Close', function () { PAGE.open = null; }, { 'aria-label': 'Close' });
var LOAD_MORE = el('Load more', function () { PAGE.shown = 3; });
function detailText(id) {
  return LINES[id].map(function (l) {
    if (l.amount < 0) { return 'Instant Savings $' + (-l.amount).toFixed(2); }
    return l.description + '\nItem # ' + l.itemNumber + '\nQty ' + l.quantity + '\n$' + (l.unitPrice * l.quantity).toFixed(2);
  }).join('\n');
}

window.location = { href: ORIGIN + '/', pathname: '/', hash: '', host: 'www.samsclub.com', hostname: 'www.samsclub.com',
  assign: function (u) {
    assigned.push(String(u));
    // The SPA scenario: the site's router turns the visit into a client-side route (no page load).
    if (CFG.spa && String(u).indexOf('/en/orders/') < 0) { window.history.pushState({}, '', String(u)); PAGE.kind = 'history'; siteOrchestra(); }
  } };
var assigned = [];
function go(path) { window.location.href = ORIGIN + path; window.location.pathname = path.split('?')[0]; }
if (CFG.start === 'history') { go('/account/history-of-purchases'); }
if (CFG.brokenLocation) { Object.defineProperty(window.location, 'pathname', { get: function () { throw new Error('location unavailable'); } }); }
if (CFG.start === 'challenge') { go('/are-you-human'); }
window.document = {
  get title() { return PAGE.challenge ? 'Robot or human?' : "Sam's Club"; },
  body: { get innerText() {
    if (PAGE.challenge) { return 'Robot or human? Press & Hold to confirm you are a human (and not a bot).'; }
    if (PAGE.kind === 'signedout') { return 'Sign In  Email  Password'; }
    if (PAGE.kind === 'home') { return "Hi, Pat  Account  Purchase History  Members save more at Sam's Club"; }
    var rows = SCENARIO === 'sams-dom' ? DOM_ROWS.slice(0, PAGE.shown).map(function (r) { return r.innerText; }).join('\n') : '';
    return 'Purchase History\nIn-Club\nOnline\n' + rows + (PAGE.open ? '\n' + detailText(PAGE.open) : '');
  } },
  querySelector: function (sel) {
    if (sel === 'main' && PAGE.kind === 'detail' && CFG.pageText) { return { innerText: ORDER_PAGE_TEXT }; }
    return PAGE.kind === 'signedout' && sel.indexOf('password') >= 0 ? {} : null;
  },
  getElementById: function (id) { return id === '__NEXT_DATA__' && PAGE.kind === 'detail' && NEXT_DATA ? { textContent: NEXT_DATA } : null; },
  querySelectorAll: function (sel) {
    if (sel === 'a[href]') { return PAGE.kind === 'home' ? MENU : []; }
    if (sel === 'h1, h2') { return PAGE.kind === 'history' ? [{ innerText: 'Purchase History' }] : []; }
    if (sel === '#px-captcha, iframe') {
      return CFG.hiddenPx ? [{ id: 'px-captcha', getAttribute: function () { return null; }, getBoundingClientRect: function () { return { width: 0, height: 0, top: 0, left: 0, bottom: 0, right: 0 }; } }] : [];
    }
    if (sel.indexOf('button') >= 0) {
      if (PAGE.kind === 'home') { return MENU; }
      if (PAGE.kind === 'detail' && CFG.receiptImage) { return [RECEIPT_LINK]; }
      if (PAGE.kind !== 'history') { return []; }
      var out = TABS.slice();
      if (SCENARIO === 'sams-dom') {
        out = out.concat(DOM_ROWS.slice(0, PAGE.shown).map(function (r) { return r.button; }));
        if (PAGE.shown < 3) { out.push(LOAD_MORE); }
        if (PAGE.open) { out.push(CLOSE); }
      }
      return out;
    }
    return [];
  }
};

/* Runs after sams_capture.js is installed: what the open page itself loads. */
function preImport() {
  if (CFG.start !== 'history') { return; }
  if (SCENARIO === 'sams-replay' || SCENARIO === 'sams-hidden-px') {
    siteCalling = true;
    window.fetch(ORIGIN + '/api/graphql', { method: 'POST', credentials: 'include',
      headers: { 'content-type': 'application/json', 'x-px-authorization': 'px-made-by-page' },
      body: JSON.stringify({ operationName: 'purchaseHistory', query: 'query purchaseHistory($input: Input) { purchaseHistory(input: $input) { trips { orderId } } }',
        variables: { input: { pageNumber: 1, pageSize: 2 } } }) });
    siteCalling = false;
  }
  if (SCENARIO === 'sams-challenge') { siteList('club'); siteDetail('S4100000001'); }
}
/* Called by the runner when the importer asked to open Purchase History. */
function onNavigate() {
  var nav = messages.filter(function (m) { return m.type === 'navigate'; }).pop();
  go(nav.url.replace(ORIGIN, ''));
  if (nav.url.indexOf('/en/orders/') >= 0) {
    // A full load: a new document with an empty capture, and the order page loads its own detail.
    window.__ptSamsCaptured = undefined;
    PAGE.kind = 'detail';
    var oid = decodeURIComponent(nav.url.split('/en/orders/')[1]);
    if (CFG.nextData) {
      NEXT_DATA = JSON.stringify({ props: { pageProps: { initialData: { data: { order: fullOrder(oid) } } } }, page: '/orders/[id]' });
    } else if (CFG.modules) {
      siteCalling = true;
      window.fetch(ORIGIN + MODULES_OP + 'c0ffee?variables=' + encodeURIComponent(JSON.stringify({ p13n: { userReqInfo: { orders: [{ orderId: oid }], userClientInfo: { callType: 'CLIENT', deviceType: 'mobile' } } },
        pageType: 'ORDER_DETAILS', tenant: 'SAMS', orderId: oid, reviewPageType: 'ORDER', reviewItemsLimit: 5 })), { method: 'GET', credentials: 'include', headers: { authorization: 'Bearer synthetic-site-token', 'x-apollo-operation-name': 'getContentLayoutModules' } });
      siteCalling = false;
    } else if (!CFG.receiptImage && !CFG.pageText) {
      siteOrderDetail(oid);
    }
    return;
  }
  PAGE.kind = 'history';
  siteList('club');
  siteDetail('S4100000001');
}

function results() {
  var failures = [];
  function check(cond, msg) { if (!cond) { failures.push(msg); } }
  var done = messages.filter(function (m) { return m.type === 'done'; })[0];
  var errors = messages.filter(function (m) { return m.type === 'error'; });
  var diag = (messages.filter(function (m) { return m.type === 'diag'; }).pop() || {}).data;
  var receiptMsgs = messages.filter(function (m) { return m.type === 'receipts'; });
  var posted = [].concat.apply([], receiptMsgs.map(function (m) { return m.receipts; }));
  var byId = {};
  function pricedCount(r) {
    var n = 0;
    (r.items || []).concat.apply(r.items || [], (r.groups || []).map(function (g) { return g.items || []; })).forEach(function (it) { if (it.priceInfo || it.unitPrice || it.amount) { n++; } });
    return n;
  }
  function score(r) { return pricedCount(r) * 1000 + (r.items || []).length + (r.groups || []).reduce(function (a, g) { return a + (g.items || []).length; }, 0); }
  posted.forEach(function (r) { var id = r._pt && r._pt.id; if (!byId[id] || score(r) > score(byId[id])) { byId[id] = r; } });
  var importer = calls.filter(function (c) { return !c.site; });
  var outbound = JSON.stringify(messages.filter(function (m) { return m.type !== 'receipts' && m.type !== 'pageText' && m.type !== 'receiptAsset'; }));
  ['SAMPLE', MEMBER, SECRET_NAME, 'S41000000', 'W52000000', 'px-made-by-page', '980100'].forEach(function (s) {
    check(outbound.indexOf(s) < 0, 'outbound diagnostics leaked a value (' + s.slice(0, 8) + '…)');
  });
  check(window.__ptSamsImportRunning === false, 'importer did not release its running flag');
  check(importer.every(function (c) { return !Object.keys(c.headers || {}).some(function (k) { return /^x-px/i.test(k); }); }), 'a bot-check header was replayed');
  check(receiptMsgs.every(function (m) { return m.receipts.length <= 10; }), 'batches must hold at most 10');
  check(!(window.__ptSamsCaptured && JSON.stringify(window.__ptSamsCaptured).indexOf('never') >= 0), 'sign-in traffic was captured');

  function lineCount(r) {
    var n = (r.items || []).length;
    (r.groups || []).forEach(function (g) { n += (g.items || []).length; });
    return n;
  }
  function hasLines(id, n) { var r = byId[id]; return r && Array.isArray(r.items) && r.items.length === n; }
  if (SCENARIO === 'sams-passive') {
    var nav = messages.filter(function (m) { return m.type === 'navigate'; })[0];
    check(nav && nav.url === HISTORY_LINK, 'should navigate to the account menu link, got ' + (nav && nav.url));
    check(errors.length === 0, 'unexpected error: ' + JSON.stringify(errors).slice(0, 200));
    check(!!done, 'no done message');
    check(hasLines('S4100000001', 3), 'O1 should carry the lines the site loaded');
    check(hasLines('S4100000002', 1) && hasLines('S4100000004', 1) && hasLines('W5200000001', 1), 'details missing: ' + Object.keys(byId).join(','));
    check(!byId.S4100000003, 'a known order was posted again');
    check(!importer.some(function (c) { return c.url.indexOf('S4100000003') >= 0; }), 'detail fetched for a known order');
    check(byId.W5200000001 && byId.W5200000001._pt.channel === 'online', 'online tab hint missing');
    check(importer.filter(function (c) { return c.url.indexOf(LIST_PATH) >= 0; }).every(function (c) { return /[?&]page=[23]\b/.test(c.url) && /limit=3/.test(c.url); }), 'replay must change only the page');
    check(!importer.some(function (c) { return c.url.indexOf(DETAIL_PATH + 'S4100000001') >= 0; }), 'O1 detail fetched although the site loaded it');
    var hist = messages.filter(function (m) { return m.type === 'history'; }).pop();
    check(hist && hist.complete === true && hist.oldest === iso(daysAgo(500)), 'history should be complete back to the oldest trip: ' + JSON.stringify(hist));
    check(messages.some(function (m) { return m.type === 'progress' && m.steps === 3 && /1 of 3 trips/.test(m.message); }), 'determinate progress missing');
    check(diag && diag.capture && diag.capture.shapes.length > 0, 'diagnostics should describe response shapes');
    check(messages.some(function (m) { return m.type === 'diag' && m.data.dom.historyLink === true; }), 'diagnostics should say the link was found');
    check(messages.some(function (m) { return m.type === 'live'; }), 'no live snapshot');
  } else if (SCENARIO === 'sams-replay' || SCENARIO === 'sams-hidden-px') {
    check(errors.length === 0, 'unexpected error: ' + JSON.stringify(errors).slice(0, 200));
    check(Object.keys(byId).length === 5 && Object.keys(byId).every(function (k) { return byId[k].items.length >= 1; }), 'expected 5 trips with lines, got ' + Object.keys(byId).length);
    var pages = importer.map(function (c) { var b = JSON.parse(c.body || '{}'); return b.variables && b.variables.input.pageNumber; });
    check(JSON.stringify(pages) === '[2,3,4]', 'pages requested should be 2,3,4, got ' + JSON.stringify(pages));
    check(importer.every(function (c) { var b = JSON.parse(c.body); return b.operationName === 'purchaseHistory' && b.variables.input.pageSize === 2 && c.method === 'POST' && c.headers['content-type'] === 'application/json'; }), 'replay changed more than the page');
    check(done && /replay/.test(done.strategy), 'strategy should include replay');
  } else if (SCENARIO === 'sams-dom') {
    check(errors.length === 0, 'unexpected error: ' + JSON.stringify(errors).slice(0, 200));
    var ids = Object.keys(byId);
    check(ids.length === 3, 'expected 3 rendered trips, got ' + ids.length);
    var all = ids.map(function (k) { return byId[k]; });
    check(all.every(function (r) { return (r.items || []).length >= 1; }), 'every trip should be opened and read');
    var first = all.filter(function (r) { return r._pt.date === iso(daysAgo(3)); })[0];
    check(first && first.items.length === 3 && first.items.some(function (l) { return l.description === 'INSTANT SAVINGS' && l.amount === '-3.00'; }), 'rendered lines (with Instant Savings) not read: ' + JSON.stringify(first && first.items));
    check(diag && diag.dom.loadMore === 1, 'Load more should be used once');
    check(done && /dom/.test(done.strategy), 'strategy should be dom, got ' + (done && done.strategy));
  } else if (SCENARIO === 'sams-challenge') {
    check(errors.length === 1 && /^NEEDS_YOU/.test(errors[0].message), 'expected NEEDS_YOU, got ' + JSON.stringify(errors));
    check(challengeAt >= 0, 'the challenge was never reached');
    check(!receiptMsgs.some(function (m) { return messages.indexOf(m) >= challengeAt; }), 'receipts were posted after the challenge');
    var after = importer.filter(function (c) { return c.at > challengeAt || (c.at === challengeAt && c.url.indexOf('S4100000002') < 0); });
    check(after.length === 0, 'requests after the challenge: ' + after.length);
    check(diag && diag.challenge === true, 'challenge not in diagnostics');
    check(!done, 'no done after a challenge');
    var lv = messages.filter(function (m) { return m.type === 'live'; }).pop();
    check(lv && lv.data.state === 'needs-you', 'live state should be needs-you');
  } else if (SCENARIO === 'sams-challenge-start') {
    check(errors.length === 1 && /^NEEDS_YOU/.test(errors[0].message), 'expected NEEDS_YOU at once');
    check(importer.length === 0 && posted.length === 0, 'nothing may run on a challenge page');
  } else if (SCENARIO === 'sams-spa') {
    var routes = messages.filter(function (m) { return m.type === 'route'; });
    check(assigned.length === 1 && routes.length >= 1 && routes[0].path === '/account/history-of-purchases', 'navigation should be a location.assign that became a route event');
    check(messages.some(function (m) { return m.type === 'live' && m.data.attempt === 2 && m.data.state === 'starting'; }), 'attempt 2 should start (live first line)');
    check(errors.length === 0, 'unexpected error: ' + JSON.stringify(errors).slice(0, 200));
    var ids = Object.keys(byId);
    check(ids.length === 5 && ids.every(function (k) { return lineCount(byId[k]) >= 1; }), 'expected 5 orders with lines, got ' + ids.length);
    var replays = importer.filter(function (c) { return c.url.indexOf(ORCH_PATH) >= 0; });
    var vs = replays.map(function (c) { return JSON.parse(query(c.url).variables).input; });
    check(vs.every(function (v) { return v.filterIds.length === 1 && v.limit === undefined && Object.keys(v).sort().join() === 'cursor,filterIds'; }), 'replay should change only filterIds and cursor');
    ['year-0', 'year-1', 'in-club', 'online', 'fuel', 'all'].forEach(function (f) { check(vs.some(function (v) { return v.filterIds[0] === f; }), 'filter not replayed: ' + f); });
    check(vs.some(function (v) { return v.cursor === 'c2'; }), 'a filter should be paged by cursor');
    check(replays.every(function (c) { return c.headers.authorization === 'Bearer synthetic-site-token' && c.method === 'GET'; }), 'replay should reuse the site request');
    var byDisplay = function (n) { return byId['2000-1234-000' + n]; };
    check(byDisplay(3) && byDisplay(3)._pt.channel === 'online' && byDisplay(4) && byDisplay(4)._pt.channel === 'fuel', 'type filters should label channels');
    check(diag && diag.operations.indexOf('PurchaseHistoryV3') >= 0, 'operation name missing in diagnostics');
    check(diag && diag.filters.some(function (f) { return /^#+$/.test(f.label); }), 'filters missing or not scrubbed');
    check(diag && diag.filterRuns && diag.filterRuns.length >= 6 && diag.filterRuns.every(function (r) { return !r.error; }), 'per-filter runs missing: ' + JSON.stringify(diag && diag.filterRuns));
    var hist2 = messages.filter(function (m) { return m.type === 'history'; }).pop();
    check(hist2 && hist2.complete === true, 'history should be complete after every year filter');
  } else if (SCENARIO === 'sams-detail-nav') {
    check(errors.length === 0 && !!done, 'unexpected error or no done: ' + JSON.stringify(errors).slice(0, 200));
    var dids = Object.keys(byId);
    check(dids.length === 5 && dids.every(function (k) { return pricedCount(byId[k]) >= 1; }), 'every trip should end with priced lines: ' + dids.map(function (k) { return k + '=' + pricedCount(byId[k]); }).join(','));
    var navs = messages.filter(function (m) { return m.type === 'navigate'; }).map(function (m) { return m.url.replace(ORIGIN, ''); });
    check(navs.some(function (u) { return u === '/en/orders/20001234001'; }), 'should open the first order page by id: ' + JSON.stringify(navs));
    var dreq = importer.filter(function (c) { return c.url.indexOf(DETAIL_OP) >= 0; });
    var dvars = dreq.map(function (c) { return JSON.parse(query(c.url).variables); });
    check(dreq.length === 4 && dvars.every(function (v) { return v.includeTax === true && /^2000123400\d$/.test(v.orderId); }), 'the detail call should be repeated for the other 4 with only the id changed');
    check(diag && diag.detailNav && diag.detailNav.worked === true && diag.detailNav.op === 'getOrderDetails' && diag.detailNav.priced === 5, 'detail diagnostics: ' + JSON.stringify(diag && diag.detailNav).slice(0, 200));
    check(messages.some(function (m) { return m.type === 'state' && m.data.pending && m.data.pending.length === 5; }), 'pending trips should be handed to the app');
  } else if (SCENARIO === 'sams-pending-incremental') {
    check(errors.length === 0 && !!done, 'unexpected error or no done: ' + JSON.stringify(errors).slice(0, 200));
    check(['2000-1234-0001', '2000-1234-0002'].every(function (k) { return byId[k] && pricedCount(byId[k]) >= 1; }), 'both pending trips should be priced: ' + Object.keys(byId).join(','));
    var pnavs = messages.filter(function (m) { return m.type === 'navigate'; }).map(function (m) { return m.url.replace(ORIGIN, ''); });
    check(pnavs.filter(function (u) { return u.indexOf('/en/orders/') === 0; }).length === 2, 'one order page per pending trip: ' + JSON.stringify(pnavs));
    check(assigned[assigned.length - 1] === ORIGIN + '/en/orders', 'should go back to the orders list at the end');
    check(diag && diag.detailNav && diag.detailNav.source === '__NEXT_DATA__' && diag.detailNav.trips.length === 2 && diag.detailNav.trips.every(function (t) { return t.priced && /^…/.test(t.trip); }), 'trip diagnostics: ' + JSON.stringify(diag && diag.detailNav).slice(0, 300));
    check(diag && diag.detailNav.nextDataPath && diag.detailNav.nextDataPath.join('/') === 'props/pageProps/initialData/data/order', 'path to the order in __NEXT_DATA__');
  } else if (SCENARIO === 'sams-detail-modules') {
    check(errors.length === 0 && !!done, 'unexpected error or no done: ' + JSON.stringify(errors).slice(0, 200));
    var mids = Object.keys(byId);
    check(mids.length === 5 && mids.every(function (k) { return pricedCount(byId[k]) >= 1; }), 'every trip priced: ' + mids.map(function (k) { return k + '=' + pricedCount(byId[k]); }).join(','));
    var mreq = importer.filter(function (c) { return c.url.indexOf(MODULES_OP) >= 0; });
    check(mreq.length === 4 && mreq.every(function (c) { var v = JSON.parse(query(c.url).variables); return v.orderId === v.p13n.userReqInfo.orders[0].orderId && v.pageType === 'ORDER_DETAILS'; }), 'replay should swap the order id in both places, got ' + mreq.length);
    check(diag && diag.detailNav && diag.detailNav.source === 'op:getContentLayoutModules' && diag.detailNav.op === 'getContentLayoutModules', 'source diagnostics: ' + JSON.stringify(diag && diag.detailNav).slice(0, 200));
  } else if (SCENARIO === 'sams-receipt-image') {
    var assets = messages.filter(function (m) { return m.type === 'receiptAsset'; });
    check(assets.length === 2 && assets.every(function (a) { return a.mime === 'image/png' && a.data === 'iVBORw0KGgoBAgM=' && /^2000-1234-000[12]$/.test(a.trip); }), 'the receipt image should be posted for each trip: ' + JSON.stringify(assets).slice(0, 200));
    check(importer.filter(function (c) { return c.url.indexOf('/receipt/') >= 0; }).length === 2, 'the image is fetched in the page');
    check(diag && diag.detailNav && diag.detailNav.receiptAsset === 'img' && diag.detailNav.trips.every(function (t) { return t.source === 'receipt-ocr:img'; }), 'OCR diagnostics: ' + JSON.stringify(diag && diag.detailNav).slice(0, 300));
    check(errors.length === 0 && !!done, 'unexpected error or no done');
  } else if (SCENARIO === 'sams-page-text') {
    var texts = messages.filter(function (m) { return m.type === 'pageText'; });
    check(texts.length === 2 && texts.every(function (t) { return t.text === ORDER_PAGE_TEXT && /^2000-1234-000[12]$/.test(t.trip); }), 'the order page text should be posted for each trip');
    check(!messages.some(function (m) { return m.type === 'renderRequest' || m.type === 'receiptAsset'; }), 'no OCR when the text was read');
    check(diag && diag.detailNav && diag.detailNav.trips.length === 2 && diag.detailNav.trips.every(function (t) { return t.source === 'page-text' && t.priced === true && t.textParse && t.textParse.lines === 3; }), 'text diagnostics: ' + JSON.stringify(diag && diag.detailNav && diag.detailNav.trips).slice(0, 300));
    check(errors.length === 0 && !!done, 'unexpected error or no done');
    var outT = JSON.stringify(messages.filter(function (m) { return m.type !== 'receipts' && m.type !== 'pageText'; }));
    check(outT.indexOf('Paper Towels') < 0, 'item text only leaves in the pageText message');
  } else if (SCENARIO === 'sams-filter-error') {
    var hist3 = messages.filter(function (m) { return m.type === 'history'; }).pop();
    check(hist3 && hist3.complete === false, 'a failed year filter must leave the history incomplete: ' + JSON.stringify(hist3));
    check(diag && diag.filterRuns.some(function (r) { return r.id === 'year-1' && r.error; }), 'the failed filter should show in diagnostics');
    check(errors.length === 0 && !!done, 'the import itself still finishes');
  } else if (SCENARIO === 'sams-script-error') {
    check(messages[0] && messages[0].type === 'live', 'the first message should be live');
    check(errors.length === 1 && /^SCRIPT/.test(errors[0].message), 'expected a SCRIPT error, got ' + JSON.stringify(errors));
  } else if (SCENARIO === 'sams-signedout') {
    check(errors.length === 1 && /^NOT_SIGNED_IN/.test(errors[0].message), 'expected NOT_SIGNED_IN, got ' + JSON.stringify(errors));
    check(importer.length === 0, 'no requests when signed out');
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO + ' (' + importer.length + ' requests, ' + Object.keys(byId).length + ' trips)';
}

/* --- Instant Savings prices (sams_prices.js) --- */
function pricesPage() {
  PAGE.kind = 'product';
  go('/ip/sample-coffee/prod123');
  if (SCENARIO === 'sams-prices-challenge') { PAGE.challenge = true; return; }
  siteCalling = true;
  window.fetch(ORIGIN + '/api/node/vivaldi/browse/products/980500001', { headers: { Accept: 'application/json' } });
  window.fetch(ORIGIN + '/api/signin/status');
  siteCalling = false;
  PRODUCT_TEXT = 'Sample Coffee\nItem # 980500001\n$17.98\nInstant Savings $4.00 off\nEnds ' + (daysAgo(-8).getMonth() + 1) + '/' + daysAgo(-8).getDate();
}
var PRODUCT_TEXT = '';
function pricesResults() {
  var failures = [];
  function check(cond, msg) { if (!cond) { failures.push(msg); } }
  var m = messages.filter(function (x) { return x.type === 'prices'; });
  check(m.length === 1, 'expected one prices message, got ' + m.length);
  var p = m[0] || {};
  if (SCENARIO === 'sams-prices-badge') {
    check(p.challenge === false, 'no challenge');
    check((p.apiTexts || []).length === 1 && /instantSavings/.test(p.apiTexts[0]), 'the site product response should be captured');
    check(!(p.apiTexts || []).some(function (t) { return /never/.test(t); }), 'sign-in responses are never captured');
    check(/Item # 980500001/.test(p.pageText || '') && /Instant Savings/.test(p.pageText || ''), 'badge text read');
    check(calls.filter(function (c) { return !c.site; }).length === 0, 'the reader never makes requests');
  } else {
    check(p.challenge === true && (p.apiTexts || []).length === 0 && !p.pageText, 'challenge reported with nothing else');
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO;
}
if (/^sams-prices/.test(SCENARIO)) {
  /* Virtual clock: a timer moves time forward by its delay, then runs. */
  var vnow = 1767000000000;
  Date.now = function () { return vnow; };
  window.setTimeout = function (fn, ms) { Promise.resolve().then(function () { vnow += (ms || 0); fn(); }); return 0; };
  Object.defineProperty(window.document.body, 'innerText', { get: function () { return PAGE.challenge ? 'Robot or human? Press & Hold' : PRODUCT_TEXT; } });
}
