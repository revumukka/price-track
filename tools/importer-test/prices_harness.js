/* Mock costco.com page for assets/costco_capture.js + assets/costco_prices.js ("Get prices from Costco.com").
 * Run on macOS with: swift tools/importer-test/run.swift. The runner sets SCENARIO first. Synthetic data only. */
var window = globalThis;
var messages = [];
var now = 1767000000000;
Date.now = function () { return now; };
/* Virtual clock: a timer moves time forward by its delay, then runs. */
window.setTimeout = function (fn, ms) { Promise.resolve().then(function () { now += (ms || 0); fn(); }); return 0; };
/* JavaScriptCore has no URL: a small stand-in (the WebView has the real one). */
window.URL = window.URL || function (u) {
  var m = /^https?:\/\/([^/]+)(\/[^?#]*)?/.exec(String(u));
  this.hostname = m ? m[1] : 'www.costco.com';
  this.pathname = m ? (m[2] || '/') : '/';
  this.href = m ? String(u) : 'https://www.costco.com/' + String(u);
};
window.PriceTrackBridge = { postMessage: function (s) { messages.push(JSON.parse(s)); } };
window.location = { href: 'https://www.costco.com/s?keyword=1896208', pathname: '/s', host: 'www.costco.com' };
var PAGE_TEXT = '';
var LD = [];
window.document = {
  title: 'Costco',
  body: { get innerText() { return PAGE_TEXT; } },
  querySelectorAll: function () { return LD.map(function (t) { return { textContent: t }; }); }
};

function response(status, text) {
  return { status: status, ok: status >= 200 && status < 300, clone: function () { return response(status, text); }, text: function () { return Promise.resolve(text); } };
}
var SEARCH = JSON.stringify({ response: { docs: [
  { item_number: '1111111', item_product_name: 'Other item', item_location_pricing_salePrice: 9.99 },
  { item_number: '1896208', item_product_name: 'Sample Cotton Swabs', item_location_pricing_listPrice: 14.99, item_location_pricing_salePrice: 12.99 }
] } });
window.fetch = function (url) {
  if (/search/.test(url)) { return Promise.resolve(response(200, SEARCH)); }
  if (/signin/.test(url)) { return Promise.resolve(response(200, '{"price": 1, "x": " 1896208 "}')); }
  return Promise.resolve(response(404, '{}'));
};

/* What the site itself does on the page, before the app injects costco_prices.js. */
function sitePage() {
  if (SCENARIO === 'prices-api') {
    window.fetch('https://search.cc-costco.com/api/apps/www_costco_com/query/www_costco_com_search?q=1896208');
    window.fetch('https://signin.costco.com/oauth?x=1');
  }
  if (SCENARIO === 'prices-page') {
    PAGE_TEXT = 'Sample Cotton Swabs, 3 x 625 ct\nItem 1896208\n$14.99\nAdd to Cart';
    LD = ['{"@type":"Product","sku":"1896208","offers":{"price":"14.99"}}', '{"@type":"Organization","name":"Costco"}'];
  }
  if (SCENARIO === 'prices-challenge') { window.document.title = 'Access Denied'; }
  if (SCENARIO === 'prices-notfound') { PAGE_TEXT = 'We were not able to find a match for 1896208. Results for other items: Item 2222222 $5.99'; }
}

function results() {
  var failures = [];
  function check(cond, msg) { if (!cond) { failures.push(msg); } }
  var m = messages.filter(function (x) { return x.type === 'prices'; });
  check(m.length === 1, 'expected exactly one prices message, got ' + m.length);
  var p = m[0] || {};
  if (SCENARIO === 'prices-api') {
    check((p.apiTexts || []).length === 1, 'site search response captured');
    check(/1896208/.test((p.apiTexts || [])[0] || ''), 'captured response has the item');
    check(!(p.apiTexts || []).some(function (t) { return /"x"/.test(t); }), 'sign-in responses are never captured');
    check(p.challenge === false, 'no challenge');
  }
  if (SCENARIO === 'prices-page') {
    check(/Item 1896208/.test(p.pageText || ''), 'page text read');
    check((p.jsonLd || []).length === 1, 'only the matching JSON-LD block');
    check(now - 1767000000000 < 9000, 'reported as soon as the item showed');
  }
  if (SCENARIO === 'prices-challenge') { check(p.challenge === true, 'challenge reported'); }
  if (SCENARIO === 'prices-notfound') {
    check((p.apiTexts || []).length === 0 && !p.challenge, 'nothing captured, no challenge');
    check(now - 1767000000000 >= 9000, 'waited the full time before giving up');
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO;
}
