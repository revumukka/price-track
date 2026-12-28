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
var CRUMBS = [];
var H1 = '';
window.document = {
  title: 'Costco',
  body: { get innerText() { return PAGE_TEXT; } },
  querySelectorAll: function (sel) {
    if (/readcrumb/.test(sel)) { return CRUMBS.map(function (t) { return { innerText: t }; }); }
    return LD.map(function (t) { return { textContent: t }; });
  },
  querySelector: function (sel) { return sel === 'h1' && H1 ? { innerText: H1 } : null; }
};

function response(status, text) {
  return { status: status, ok: status >= 200 && status < 300, clone: function () { return response(status, text); }, text: function () { return Promise.resolve(text); } };
}
var SEARCH = JSON.stringify({ response: { docs: [
  { item_number: '1111111', item_product_name: 'Other item', item_location_pricing_salePrice: 9.99 },
  { item_number: '1896208', item_product_name: 'Sample Cotton Swabs', item_location_pricing_listPrice: 14.99, item_location_pricing_salePrice: 12.99 }
] } });
var fetchCalls = [];
/* The site's own `products` op response (synthetic): costco.com online entry plus one warehouse entry. */
var PRODUCTS = JSON.stringify({ data: { products: {
  catalogData: [{ itemNumber: '1896208', itemId: '100000001', published: true, locale: 'en-us',
    priceData: { price: '14.99', listPrice: '14.99' }, description: { shortDescription: 'Sample Cotton Swabs' } }],
  fulfillmentData: [
    { itemNumber: '1896208', warehouseNumber: '847_0-wm', channel: 'online', price: 14.99, listPrice: 14.99 },
    { itemNumber: '1111111', warehouseNumber: '115', channel: 'warehouse', price: 3.49, listPrice: 3.49 },
    { itemNumber: '1896208', warehouseNumber: '115', channel: 'warehouse', price: 12.49, listPrice: 12.49 }
  ] } } });
window.fetch = function (url) {
  fetchCalls.push(String(url));
  if (/products\/graphql/.test(url)) { return Promise.resolve(response(200, PRODUCTS)); }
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
  if (SCENARIO === 'prices-warehouse') {
    /* The product page's own scripts ask for the item with the member's warehouse. */
    window.fetch('https://ecom-api.costco.com/ebusiness/product/v1/products/graphql', {
      method: 'POST',
      body: JSON.stringify({ query: 'query products($itemNumbers: [String]) { products(itemNumbers: $itemNumbers) { catalogData { itemNumber } } }',
        variables: { itemNumbers: ['1896208'], clientId: 'synthetic-client', locale: ['en-US'], warehouseNumber: '115', channel: 'warehouse' } })
    });
    PAGE_TEXT = 'Sample Cotton Swabs\nItem 1896208\n$14.99';
  }
  if (SCENARIO === 'prices-product') {
    /* A product page: JSON-LD Product and BreadcrumbList, a rendered breadcrumb and heading. */
    PAGE_TEXT = 'Sample Cotton Swabs, 3 x 625 ct\nItem 1896208\n$14.99';
    H1 = 'Sample Cotton Swabs, 3 x 625 ct';
    CRUMBS = ['Home', 'Health & Personal Care', 'Cotton Swabs'];
    LD = ['{"@type":"Product","sku":"1896208","name":"Sample Cotton Swabs, 3 x 625 ct","offers":{"price":"14.99"}}',
      '{"@type":"BreadcrumbList","itemListElement":[{"position":1,"name":"Home"},{"position":2,"name":"Health & Personal Care"},{"position":3,"name":"Cotton Swabs"}]}'];
  }
  if (SCENARIO === 'prices-notfound') { PAGE_TEXT = 'We were not able to find a match for 1896208. Results for other items: Item 2222222 $5.99'; }
}

function results() {
  var failures = [];
  function check(cond, msg) { if (!cond) { failures.push(msg); } }
  var m = messages.filter(function (x) { return x.type === 'prices'; });
  check(m.length === 1, 'expected exactly one prices message, got ' + m.length);
  var p = m[0] || {};
  if (SCENARIO === 'prices-product') {
    check(p.heading === 'Sample Cotton Swabs, 3 x 625 ct', 'heading not read: ' + p.heading);
    check(JSON.stringify(p.breadcrumb) === JSON.stringify(['Home', 'Health & Personal Care', 'Cotton Swabs']), 'breadcrumb not read: ' + JSON.stringify(p.breadcrumb));
    check(p.challenge === false, 'not a challenge');
  }
  if (SCENARIO === 'prices-challenge') {
    check((p.breadcrumb || []).length === 0 && !p.heading, 'a challenge page must not report a name or breadcrumb');
  }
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
  if (SCENARIO === 'prices-warehouse') {
    var api = p.apiTexts || [];
    check(api.length === 1, 'the site\'s products response captured, got ' + api.length);
    var parsed = null;
    try { parsed = JSON.parse(api[0] || ''); } catch (e) { parsed = null; }
    var entries = parsed && parsed.data && parsed.data.products && parsed.data.products.fulfillmentData || [];
    var wh = entries.filter(function (x) { return x.itemNumber === '1896208' && x.warehouseNumber === '115'; });
    check(wh.length === 1 && wh[0].price === 12.49, 'warehouse entry for the item is in the captured response');
    check(p.challenge === false, 'no challenge');
    /* Only the page itself called the products API: the reader never makes requests. */
    check(fetchCalls.filter(function (u) { return /products\/graphql/.test(u); }).length === 1, 'products API called once, by the site');
    check(fetchCalls.length === 1, 'no other requests');
  }
  if (SCENARIO === 'prices-notfound') {
    check((p.apiTexts || []).length === 0 && !p.challenge, 'nothing captured, no challenge');
    check(now - 1767000000000 >= 9000, 'waited the full time before giving up');
  }
  return failures.length ? 'FAIL ' + SCENARIO + '\n  ' + failures.join('\n  ') : 'PASS ' + SCENARIO;
}
