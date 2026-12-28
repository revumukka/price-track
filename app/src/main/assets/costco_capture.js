/*
 * Price Track: document-start request capture. Injected (only on https://www.costco.com) before the
 * site's own scripts run. It wraps fetch and XMLHttpRequest and remembers the Costco API calls the
 * site itself makes, so the receipts importer can reuse the exact same request shape:
 *   - headers: every request header of *.costco.com API calls (the classic session headers are also
 *     kept in a flat map: costco-x-authorization, costco-x-wcs-clientid, client-identifier,
 *     costco.env, costco.service)
 *   - request: URL, method, credentials mode and the JSON body (GraphQL query text, operationName,
 *     variables)
 *   - response: the parsed JSON of receipt-related responses (receiptsWithCounts, or anything that
 *     contains receipts / itemArray)
 * Everything is kept in bounded ring buffers in a private variable inside this page
 * (window.__cpwCaptured). Nothing is sent anywhere: no values ever leave the page, and sign-in
 * traffic and bodies that mention a password are never recorded.
 */
(function () {
  'use strict';
  if (window.__cpwCaptureInstalled) { return; }
  window.__cpwCaptureInstalled = true;
  var WANTED = ['costco-x-authorization', 'costco-x-wcs-clientid', 'client-identifier', 'costco.env', 'costco.service'];
  var MAX_REQUESTS = 25;
  var MAX_RESPONSES = 8;
  var MAX_BODY = 32768;
  var MAX_RESPONSE = 4000000;
  var SENSITIVE_URL = /signin|logon|login|logout|password|oauth|authorize|\/token\b|b2c/i;
  var INTERESTING_URL = /graphql|receipt|order|purchase|transaction/i;
  /* Receipt lists, plus any other transaction lists the Orders page loads (refunds, adjustments). */
  /* Also Costco.com online orders (getOnlineOrders): order lists with their line items. */
  var RECEIPT_TEXT = /"receipts"\s*:|"itemArray"\s*:|"transactionBarcode"\s*:|"transactionType"\s*:|"refunds?\w*"\s*:|"adjustments?\w*"\s*:|"orderLineItems"\s*:|"bcOrders"\s*:/;
  /* Product search/detail responses (for "Get prices from Costco.com"): text kept as is, a few at a time. */
  var MAX_PRODUCTS = 12;
  var MAX_PRODUCT = 3000000;
  var PRODUCT_TEXT = /price/i;
  var ITEMISH = /[^0-9][0-9]{6,7}[^0-9]/;

  /* The importer uses the untouched fetch so its own requests are never mistaken for the site's. */
  var originalFetch = window.fetch;
  try {
    Object.defineProperty(window, '__cpwRawFetch', { value: originalFetch, enumerable: false, configurable: false, writable: false });
  } catch (e) { window.__cpwRawFetch = originalFetch; }

  /* Frames of www.costco.com share one store with the top page (where the importer runs). */
  function root() {
    try {
      if (window.top && window.top !== window && window.top.location.host === location.host) { return window.top; }
    } catch (e) { /* cross-origin parent */ }
    return window;
  }
  function store() {
    var r = root();
    var cap = r.__cpwCaptured;
    if (!cap || typeof cap !== 'object') { cap = {}; r.__cpwCaptured = cap; }
    if (!cap.headers || typeof cap.headers !== 'object') { cap.headers = {}; }
    if (!Array.isArray(cap.requests)) { cap.requests = []; }
    if (!Array.isArray(cap.responses)) { cap.responses = []; }
    if (!cap.seq) { cap.seq = 0; }
    return cap;
  }

  function absolute(url) {
    try { return new URL(String(url), location.href).href || String(url); } catch (e) { return String(url); }
  }
  function hostOf(url) {
    try { return new URL(String(url), location.href).hostname.toLowerCase(); } catch (e) { return ''; }
  }
  function isCostcoApi(url) {
    var host = hostOf(url);
    return host === 'costco.com' || host.slice(-11) === '.costco.com';
  }
  /* costco.com and its search/catalog hosts (*.cc-costco.com); never sign-in URLs. */
  function isProductSource(url) {
    var host = hostOf(url);
    var ok = host === 'costco.com' || host.slice(-11) === '.costco.com' || host === 'cc-costco.com' || host.slice(-14) === '.cc-costco.com';
    return ok && !SENSITIVE_URL.test(String(url));
  }
  function inspectProduct(url, text) {
    if (typeof text !== 'string' || !text || text.length > MAX_PRODUCT) { return; }
    if (!PRODUCT_TEXT.test(text) || !ITEMISH.test(text)) { return; }
    var c = text.charAt(0);
    if (c !== '{' && c !== '[') { return; }
    var cap = store();
    if (!Array.isArray(cap.products)) { cap.products = []; }
    cap.products.push({ url: absolute(url), text: text, at: Date.now() });
    while (cap.products.length > MAX_PRODUCTS) { cap.products.shift(); }
  }

  function normalize(headers) {
    var out = {};
    if (!headers) { return out; }
    try {
      if (typeof Headers !== 'undefined' && headers instanceof Headers) {
        headers.forEach(function (v, k) { out[String(k).toLowerCase()] = String(v); });
      } else if (Array.isArray(headers)) {
        headers.forEach(function (pair) { if (pair && pair.length > 1) { out[String(pair[0]).toLowerCase()] = String(pair[1]); } });
      } else if (typeof headers === 'object') {
        Object.keys(headers).forEach(function (k) {
          if (headers[k] !== undefined && headers[k] !== null) { out[String(k).toLowerCase()] = String(headers[k]); }
        });
      }
    } catch (e) { /* ignore */ }
    return out;
  }

  function operationName(query) {
    var m = /^\s*(?:query|mutation)\s+(\w+)/.exec(query) || /\{\s*(\w+)/.exec(query);
    return m ? m[1] : '';
  }

  function attachBody(entry, body) {
    if (typeof body !== 'string' || !body || body.length > MAX_BODY || /password/i.test(body)) { return; }
    entry.body = body;
    try {
      var json = JSON.parse(body);
      if (json && typeof json === 'object' && !Array.isArray(json) && typeof json.query === 'string') {
        entry.gql = {
          operationName: json.operationName || operationName(json.query),
          query: json.query,
          variables: json.variables && typeof json.variables === 'object' ? json.variables : {}
        };
      }
    } catch (e) { /* not JSON */ }
  }

  function record(url, method, rawHeaders, body, credentials, via) {
    if (!isCostcoApi(url) || SENSITIVE_URL.test(String(url))) { return null; }
    var headers = normalize(rawHeaders);
    var cap = store();
    var touched = false;
    Object.keys(headers).forEach(function (k) {
      if (WANTED.indexOf(k) >= 0) { cap.headers[k] = headers[k]; touched = true; }
    });
    if (touched) { cap.url = hostOf(url); cap.at = Date.now(); }
    if (!headers['costco-x-authorization'] && !INTERESTING_URL.test(String(url))) { return null; }
    var entry = {
      id: ++cap.seq,
      url: absolute(url),
      method: String(method || 'GET').toUpperCase(),
      headers: headers,
      body: null,
      gql: null,
      credentials: credentials || null,
      via: via,
      status: null,
      at: Date.now()
    };
    attachBody(entry, body);
    cap.requests.push(entry);
    while (cap.requests.length > MAX_REQUESTS) { cap.requests.shift(); }
    return entry;
  }

  function inspectResponse(entry, text) {
    if (!entry || typeof text !== 'string' || !text || text.length > MAX_RESPONSE) { return; }
    var op = entry.gql ? (entry.gql.operationName + ' ' + entry.gql.query) : '';
    if (!/receipt|onlineorders/i.test(op) && !RECEIPT_TEXT.test(text)) { return; }
    var json;
    try { json = JSON.parse(text); } catch (e) { return; }
    var cap = store();
    cap.responses.push({
      requestId: entry.id,
      url: entry.url,
      operationName: entry.gql ? entry.gql.operationName : '',
      status: entry.status,
      json: json,
      at: Date.now()
    });
    while (cap.responses.length > MAX_RESPONSES) { cap.responses.shift(); }
  }

  if (typeof originalFetch === 'function') {
    window.fetch = function (input, init) {
      var entry = null;
      try {
        var isRequest = input && typeof input === 'object' && typeof input.url === 'string';
        var url = typeof input === 'string' ? input : (input && input.url) || String(input || '');
        var headers = normalize(isRequest ? input.headers : null);
        var extra = normalize(init && init.headers);
        Object.keys(extra).forEach(function (k) { headers[k] = extra[k]; });
        var method = (init && init.method) || (isRequest && input.method) || 'GET';
        var credentials = (init && init.credentials) || null;
        var body = init && typeof init.body === 'string' ? init.body : null;
        entry = record(url, method, headers, body, credentials, 'fetch');
        if (entry && body === null && isRequest && typeof input.clone === 'function') {
          input.clone().text().then(function (t) { attachBody(entry, t); }, function () { /* ignore */ });
        }
      } catch (e) { entry = null; }
      var pending = originalFetch.apply(this, arguments);
      var productUrl = null;
      try {
        var u = typeof input === 'string' ? input : (input && input.url) || '';
        if (isProductSource(u)) { productUrl = u; }
      } catch (e) { productUrl = null; }
      if ((!entry && !productUrl) || !pending || typeof pending.then !== 'function') { return pending; }
      return pending.then(function (resp) {
        try {
          if (entry) { entry.status = resp && resp.status; }
          if (resp && typeof resp.clone === 'function') {
            resp.clone().text().then(function (t) {
              if (entry) { inspectResponse(entry, t); }
              if (productUrl) { inspectProduct(productUrl, t); }
            }, function () { /* ignore */ });
          }
        } catch (e) { /* ignore */ }
        return resp;
      });
    };
  }

  /* Single-page route changes fire no page load: tell the app (it may be waiting to run the importer there). */
  function routed(kind) {
    try {
      if (window.top && window.top !== window) { return; }
      var b = window.PriceTrackBridge;
      if (b && typeof b.postMessage === 'function') { b.postMessage(JSON.stringify({ type: 'route', kind: kind, path: String(location.pathname || '') + String(location.hash || '').split('?')[0].slice(0, 120) })); }
    } catch (e) { /* ignore */ }
  }
  try {
    var hist = window.history;
    ['pushState', 'replaceState'].forEach(function (name) {
      var orig = hist && hist[name];
      if (typeof orig !== 'function') { return; }
      hist[name] = function () {
        var before = String(location.href || '');
        var r = orig.apply(this, arguments);
        if (String(location.href || '') !== before) { routed(name); }
        return r;
      };
    });
    if (typeof window.addEventListener === 'function') {
      window.addEventListener('popstate', function () { routed('popstate'); });
      window.addEventListener('hashchange', function () { routed('hashchange'); });
    }
  } catch (e) { /* ignore */ }

  var XHR = window.XMLHttpRequest;
  if (XHR && XHR.prototype) {
    var open = XHR.prototype.open;
    var setHeader = XHR.prototype.setRequestHeader;
    var send = XHR.prototype.send;
    XHR.prototype.open = function (method, url) {
      this.__cpwUrl = url;
      this.__cpwMethod = method;
      this.__cpwHeaders = {};
      return open.apply(this, arguments);
    };
    XHR.prototype.setRequestHeader = function (name, value) {
      try {
        if (this.__cpwHeaders && isCostcoApi(this.__cpwUrl)) { this.__cpwHeaders[String(name).toLowerCase()] = String(value); }
      } catch (e) { /* ignore */ }
      return setHeader.apply(this, arguments);
    };
    XHR.prototype.send = function (body) {
      try {
        var xhr = this;
        var entry = record(xhr.__cpwUrl, xhr.__cpwMethod, xhr.__cpwHeaders, typeof body === 'string' ? body : null,
          xhr.withCredentials ? 'include' : null, 'xhr');
        var productXhr = isProductSource(xhr.__cpwUrl);
        if ((entry || productXhr) && typeof xhr.addEventListener === 'function') {
          xhr.addEventListener('load', function () {
            try {
              if (entry) { entry.status = xhr.status; }
              var type = xhr.responseType || '';
              var text = type === '' || type === 'text' ? xhr.responseText : (type === 'json' ? JSON.stringify(xhr.response) : null);
              if (entry) { inspectResponse(entry, text); }
              if (productXhr) { inspectProduct(xhr.__cpwUrl, text); }
            } catch (e) { /* ignore */ }
          });
        }
      } catch (e) { /* ignore */ }
      return send.apply(this, arguments);
    };
  }
})();
