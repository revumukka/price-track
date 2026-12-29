/*
 * Price Track: document-start capture for samsclub.com. Injected (only on https://www.samsclub.com)
 * before the site's own scripts run. It wraps fetch and XMLHttpRequest and remembers, inside this
 * page only (window.__ptSamsCaptured), the site's own requests and JSON responses that look like
 * purchase history (trip/order lists and receipt details) or product prices, so the importer can
 * read them (passive) or repeat the exact same request with only paging or dates changed (replay).
 *   - requests: URL, method, credentials mode, header names and values, JSON body
 *   - responses: the parsed JSON of purchase-history-like responses
 *   - products: the raw text of product/search responses mentioning a price
 * Nothing is sent anywhere. Sign-in, account and bot-check traffic, and any body that mentions a
 * password, are never recorded. Bot-check headers are dropped from what is kept.
 */
(function () {
  'use strict';
  if (window.__ptSamsCaptureInstalled) { return; }
  window.__ptSamsCaptureInstalled = true;
  var MAX_REQUESTS = 60;
  var MAX_PRICED = 6;
  var API_PATH = /\/(orchestra|api)\//i;
  var PRICE_KEYS = /"(price|amount|linePrice|unitPrice|subtotal|subTotal|itemPrice|totalPrice)"\s*:/;
  var MAX_RESPONSES = 12;
  var MAX_PRODUCTS = 12;
  var MAX_BODY = 32768;
  var MAX_RESPONSE = 4000000;
  var SENSITIVE_URL = /sign-?in|log-?in|logout|password|oauth|authorize|\/token\b|identity|\/auth\b|register|perimeterx|\/px\/|captcha|are-you-human|blocked|payment|wallet|giftcard/i;
  /* Headers set by bot-check scripts: never kept or replayed. */
  var BOT_HEADER = /^(x-px|_px|x-acf|x-akamai|akamai|x-kpsdk|x-dtpc|x-recaptcha|x-captcha|x-hmac|x-signature)/i;
  var HISTORY_URL = /order|purchase|receipt|history|trip|transaction|visit/i;
  var HISTORY_TEXT = /"(orders?|orderList|orderDetails?|purchaseDetails?|purchaseHistory|purchases|trips?|tripList|transactions?|receipts?|visits?|orderLines|lineItems|orderItems|tripItems|tcNumber|orderId|orderNumber|tripId|displayId|purchaseOrderId)"\s*:/;
  var PRODUCT_URL = /product|search|\/ip\/|\/s\/|catalog|item|price|browse/i;
  var PRICE_TEXT = /price|saving/i;

  var originalFetch = window.fetch;
  try {
    Object.defineProperty(window, '__ptSamsRawFetch', { value: originalFetch, enumerable: false, configurable: false, writable: false });
  } catch (e) { window.__ptSamsRawFetch = originalFetch; }

  function root() {
    try {
      if (window.top && window.top !== window && window.top.location.host === location.host) { return window.top; }
    } catch (e) { /* cross-origin parent */ }
    return window;
  }
  function store() {
    var r = root();
    var cap = r.__ptSamsCaptured;
    if (!cap || typeof cap !== 'object') { cap = {}; r.__ptSamsCaptured = cap; }
    if (!Array.isArray(cap.requests)) { cap.requests = []; }
    if (!Array.isArray(cap.responses)) { cap.responses = []; }
    if (!Array.isArray(cap.products)) { cap.products = []; }
    if (!cap.seq) { cap.seq = 0; }
    return cap;
  }
  function absolute(url) {
    try { return new URL(String(url), location.href).href || String(url); } catch (e) { return String(url); }
  }
  function hostOf(url) {
    try { return new URL(String(url), location.href).hostname.toLowerCase(); } catch (e) { return ''; }
  }
  function isSams(url) {
    var host = hostOf(url);
    return (host === 'samsclub.com' || host.slice(-13) === '.samsclub.com') && !SENSITIVE_URL.test(String(url));
  }
  function normalize(headers) {
    var out = {};
    if (!headers) { return out; }
    function put(k, v) {
      k = String(k).toLowerCase();
      if (!BOT_HEADER.test(k) && k !== 'cookie') { out[k] = String(v); }
    }
    try {
      if (typeof Headers !== 'undefined' && headers instanceof Headers) {
        headers.forEach(function (v, k) { put(k, v); });
      } else if (Array.isArray(headers)) {
        headers.forEach(function (pair) { if (pair && pair.length > 1) { put(pair[0], pair[1]); } });
      } else if (typeof headers === 'object') {
        Object.keys(headers).forEach(function (k) { if (headers[k] !== undefined && headers[k] !== null) { put(k, headers[k]); } });
      }
    } catch (e) { /* ignore */ }
    return out;
  }
  /* The name of a site API call (its GraphQL operation, else its path with ids masked): names only. */
  function opLabel(url, headers) {
    var h = normalize(headers);
    var name = h['x-apollo-operation-name'] || '';
    if (!name) {
      var m = /graphql\/([A-Za-z]+)/.exec(String(url));
      name = m ? m[1] : String(url).split('?')[0].replace(/^https?:\/\/[^/]+/, '').split('/').map(function (x) { return /\d{3,}|[A-Za-z0-9_-]{20,}/.test(x) ? '<id>' : x; }).join('/');
    }
    return name.slice(0, 80);
  }
  function record(url, method, headers, body, credentials, via) {
    if (!isSams(url)) { return null; }
    var api = API_PATH.test(String(url).split('?')[0]);
    if (api) {
      var c0 = store();
      if (!Array.isArray(c0.ops)) { c0.ops = []; }
      var label = opLabel(url, headers);
      if (c0.ops.indexOf(label) < 0 && c0.ops.length < 40) { c0.ops.push(label); }
    }
    // Purchase history calls, and on order pages any site API call (its response may carry the prices).
    if (!api && !HISTORY_URL.test(String(url).split('?')[0] + ' ' + (typeof body === 'string' ? body.slice(0, 2000) : ''))) { return null; }
    var cap = store();
    var entry = { id: ++cap.seq, url: absolute(url), method: String(method || 'GET').toUpperCase(), headers: normalize(headers),
      body: null, json: null, credentials: credentials || null, via: via, status: null, at: Date.now() };
    attachBody(entry, body);
    cap.requests.push(entry);
    while (cap.requests.length > MAX_REQUESTS) { cap.requests.shift(); }
    return entry;
  }
  function attachBody(entry, body) {
    if (typeof body !== 'string' || !body || body.length > MAX_BODY || /password/i.test(body)) { return; }
    entry.body = body;
    try { var j = JSON.parse(body); if (j && typeof j === 'object') { entry.json = j; } } catch (e) { /* not JSON */ }
  }
  function inspect(entry, url, text) {
    if (typeof text !== 'string' || !text || text.length > MAX_RESPONSE) { return; }
    var c = text.charAt(0);
    if (c !== '{' && c !== '[') { return; }
    var cap = store();
    // A site API answered with JSON: the page is not behind a human check.
    if (!entry || (entry.status >= 200 && entry.status < 300)) { cap.okAt = Date.now(); cap.okCount = (cap.okCount || 0) + 1; }
    // Order pages: keep the body of any orders GraphQL call (its keys are not known yet).
    if (entry && (HISTORY_TEXT.test(text) || /\/orchestra\/orders\/graphql\//i.test(String(entry.url)))) {
      var json;
      try { json = JSON.parse(text); } catch (e) { json = null; }
      if (json) {
        cap.responses.push({ requestId: entry.id, url: entry.url, status: entry.status, json: json, at: Date.now() });
        while (cap.responses.length > MAX_RESPONSES) { cap.responses.shift(); }
      }
    }
    // Any site API answer with price-like keys (kept a few at a time; the importer looks for the order in it).
    if (entry && API_PATH.test(String(entry.url).split('?')[0]) && PRICE_KEYS.test(text) && !HISTORY_TEXT.test(text)) {
      var pj;
      try { pj = JSON.parse(text); } catch (e) { pj = null; }
      if (pj) {
        if (!Array.isArray(cap.priced)) { cap.priced = []; }
        cap.priced.push({ requestId: entry.id, url: entry.url, status: entry.status, json: pj, at: Date.now() });
        while (cap.priced.length > MAX_PRICED) { cap.priced.shift(); }
      }
    }
    if (PRODUCT_URL.test(String(url)) && PRICE_TEXT.test(text) && /\d{6,}/.test(text)) {
      cap.products.push({ url: absolute(url), text: text, at: Date.now() });
      while (cap.products.length > MAX_PRODUCTS) { cap.products.shift(); }
    }
  }

  if (typeof originalFetch === 'function') {
    window.fetch = function (input, init) {
      var entry = null;
      var url = '';
      try {
        var isRequest = input && typeof input === 'object' && typeof input.url === 'string';
        url = typeof input === 'string' ? input : (input && input.url) || String(input || '');
        var headers = normalize(isRequest ? input.headers : null);
        var extra = normalize(init && init.headers);
        Object.keys(extra).forEach(function (k) { headers[k] = extra[k]; });
        var method = (init && init.method) || (isRequest && input.method) || 'GET';
        var body = init && typeof init.body === 'string' ? init.body : null;
        entry = record(url, method, headers, body, (init && init.credentials) || null, 'fetch');
        if (entry && body === null && isRequest && typeof input.clone === 'function') {
          input.clone().text().then(function (t) { attachBody(entry, t); }, function () { /* ignore */ });
        }
      } catch (e) { entry = null; }
      var pending = originalFetch.apply(this, arguments);
      if (!isSams(url) || !pending || typeof pending.then !== 'function') { return pending; }
      return pending.then(function (resp) {
        try {
          if (entry) { entry.status = resp && resp.status; }
          if (resp && typeof resp.clone === 'function') {
            resp.clone().text().then(function (t) { inspect(entry, url, t); }, function () { /* ignore */ });
          }
        } catch (e) { /* ignore */ }
        return resp;
      });
    };
  }

  /* Single-page route changes fire no page load: tell the app so it can run the importer on the new page. */
  function routed(kind) {
    try {
      if (window.top && window.top !== window) { return; }
      var b = window.PriceTrackBridge;
      if (b && typeof b.postMessage === 'function') { b.postMessage(JSON.stringify({ type: 'route', kind: kind, path: String(location.pathname || '') })); }
    } catch (e) { /* ignore */ }
  }
  try {
    var hist = window.history;
    ['pushState', 'replaceState'].forEach(function (name) {
      var orig = hist && hist[name];
      if (typeof orig !== 'function') { return; }
      hist[name] = function () {
        var before = String(location.pathname || '');
        var r = orig.apply(this, arguments);
        if (String(location.pathname || '') !== before) { routed(name); }
        return r;
      };
    });
    if (typeof window.addEventListener === 'function') { window.addEventListener('popstate', function () { routed('popstate'); }); }
  } catch (e) { /* ignore */ }

  var XHR = window.XMLHttpRequest;
  if (XHR && XHR.prototype) {
    var open = XHR.prototype.open;
    var setHeader = XHR.prototype.setRequestHeader;
    var send = XHR.prototype.send;
    XHR.prototype.open = function (method, url) {
      this.__ptUrl = url;
      this.__ptMethod = method;
      this.__ptHeaders = {};
      return open.apply(this, arguments);
    };
    XHR.prototype.setRequestHeader = function (name, value) {
      try { if (this.__ptHeaders) { this.__ptHeaders[String(name)] = String(value); } } catch (e) { /* ignore */ }
      return setHeader.apply(this, arguments);
    };
    XHR.prototype.send = function (body) {
      try {
        var xhr = this;
        if (isSams(xhr.__ptUrl) && typeof xhr.addEventListener === 'function') {
          var entry = record(xhr.__ptUrl, xhr.__ptMethod, xhr.__ptHeaders, typeof body === 'string' ? body : null, xhr.withCredentials ? 'include' : null, 'xhr');
          xhr.addEventListener('load', function () {
            try {
              if (entry) { entry.status = xhr.status; }
              var type = xhr.responseType || '';
              var text = type === '' || type === 'text' ? xhr.responseText : (type === 'json' ? JSON.stringify(xhr.response) : null);
              inspect(entry, xhr.__ptUrl, text);
            } catch (e) { /* ignore */ }
          });
        }
      } catch (e) { /* ignore */ }
      return send.apply(this, arguments);
    };
  }
})();
