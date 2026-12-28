/*
 * Price Track receipt importer. Runs INSIDE the costco.com page the user signed in to, using that
 * page's own session (no credentials are read, stored or automated).
 *
 * Costco's "Orders & Purchases" page loads receipts from a GraphQL endpoint:
 *   POST https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql
 *   headers: costco-x-authorization: Bearer <id token>, costco-x-wcs-clientId, client-identifier,
 *            costco.env, costco.service
 * Costco changes the exact request shape from time to time, so the importer prefers to copy what the
 * site itself does. costco_capture.js (a document-start script) records the site's own API requests
 * (URL, method, headers, GraphQL body) and receipt responses inside the page. Strategies, in order:
 *   1. passive:   a captured site response already contains receipts: use it. Missing item details
 *                 are fetched by replaying the site's own captured detail request (only the barcode
 *                 changes) or, failing that, our detail query.
 *   2. replay:    replay the site's captured list request with its exact headers, variable names,
 *                 date format and chunk size, changing only the dates, paging back over the lookback
 *                 period (also used after passive for the older months the site did not load).
 *   3. hardcoded: our own receiptsWithCounts query (then the legacy receipts query), with the token
 *                 the site actually sends (captured costco-x-authorization) or, failing that, a token
 *                 found in localStorage / sessionStorage (raw JWTs or MSAL cache entries).
 * ANY failure (HTTP 400 gateway faults included) moves on to the next strategy. When everything fails
 * on the first run, the importer asks the app to open Orders & Purchases (link read from the page),
 * and on the second run it waits up to 20 s for the site's own API calls (clicking the Warehouse tab if
 * needed) and tries again. Signed-out is only reported for real signed-out cues.
 *
 * Refunds: the list asks for documentType/documentSubType "all" and also probes a refund sub type
 * (pruned for the rest of the run when Costco rejects it). Refund receipts, negative lines and price
 * adjustment lines ("PRICE ADJ", "P/A", "ADJ") are passed through untouched.
 *
 * Results are posted back to the app with PriceTrackBridge.postMessage(JSON). Privacy-safe
 * diagnostics (key and header names, variable names, date formats; never token, cookie, email, name
 * or membership values) are posted with every result.
 * Placeholders replaced by the app: __LOOKBACK_MONTHS__, __ATTEMPT__, __MODE__, __SINCE__, __KNOWN__
 */
(function () {
  'use strict';
  var BRIDGE = window.PriceTrackBridge;
  function post(msg) {
    try { BRIDGE.postMessage(JSON.stringify(msg)); } catch (e) { /* bridge unavailable */ }
  }
  if (!BRIDGE) { return; }
  if (window.__cpwImportRunning) { post({ type: 'error', message: 'BUSY: An import is already running.' }); return; }
  window.__cpwImportRunning = true;
  // "Stop, continue later": the app sets this; what was saved stays, the next sync continues.
  window.__cpwStop = false;

  var LOOKBACK_MONTHS = __LOOKBACK_MONTHS__;
  var ATTEMPT = __ATTEMPT__;
  // 'full': page back through the whole account history; 'incremental': since SINCE (the last receipt minus 35 days).
  var MODE = '__MODE__';
  var FULL = MODE === 'full';
  var SINCE = '__SINCE__';
  // Receipts already saved with priced lines: not fetched or posted again (makes a long import resumable).
  var KNOWN = __KNOWN__;
  var knownSet = {};
  (KNOWN || []).forEach(function (b) { knownSet[String(b)] = true; });
  var MAX_YEARS = 3;
  var CHUNK_DAYS = 92;
  var EMPTY_CHUNKS_TO_STOP = 2;
  var DEFAULT_ORDERS_URL = 'https://www.costco.com/myaccount/#/app/4900eb1f-0c10-4bd9-99c3-c59e6c1ecebf/ordersandpurchases';
  var ENDPOINT = 'https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql';
  var CLIENT_IDENTIFIER = '481b1aec-aa3b-454b-b81b-48187e28f205';
  var NON_MERCH = /gas|fuel|car\s*wash/i;
  var FORBIDDEN_HEADER = /^(content-length|host|cookie|cookie2|origin|referer|user-agent|accept-encoding|connection|keep-alive|te|trailer|transfer-encoding|upgrade|via|sec-|proxy-)/i;
  var WAIT_MS = 20000;
  var MAX_REPLAY_PAGES = 40;
  var rawFetch = typeof window.__cpwRawFetch === 'function' ? window.__cpwRawFetch : window.fetch;

  // documentType, documentSubType, transactionType and a negative total identify refund (return) receipts.
  var RECEIPT_FIELDS = ['warehouseName', 'receiptType', 'documentType', 'documentSubType', 'transactionDateTime', 'transactionDate',
    'companyNumber', 'warehouseNumber', 'operatorNumber', 'warehouseShortName', 'registerNumber',
    'transactionNumber', 'transactionType', 'transactionBarcode', 'total', 'totalItemCount', 'subTotal',
    'taxes', 'instantSavings', 'membershipNumber'];
  var ITEM_FIELDS = ['itemNumber', 'itemDescription01', 'frenchItemDescription1', 'itemDescription02',
    'frenchItemDescription2', 'itemIdentifier', 'unit', 'amount', 'taxFlag'];
  // Department and fuel fields (Insights, gas) are asked only in the detail query, never in list queries.
  var DETAIL_ITEM_FIELDS = ITEM_FIELDS.concat(['itemDepartmentNumber', 'itemUnitPriceAmount', 'fuelUnitQuantity', 'fuelGradeDescription']);
  // The field set the costco.com Orders page itself is known to request.
  var SITE_RECEIPT_FIELDS = ['warehouseName', 'receiptType', 'documentType', 'transactionDateTime', 'transactionDate',
    'companyNumber', 'warehouseNumber', 'operatorNumber', 'warehouseShortName', 'registerNumber', 'transactionNumber',
    'transactionType', 'transactionBarcode', 'total', 'subTotal', 'taxes', 'totalItemCount'];
  var SITE_ITEM_FIELDS = ['itemNumber', 'itemDescription01', 'itemDescription02', 'unit', 'amount', 'taxFlag', 'itemUnitPriceAmount'];

  function fieldSet(r, i) { return { receipt: (r || RECEIPT_FIELDS).slice(), item: (i || ITEM_FIELDS).slice() }; }
  var listFields = fieldSet();
  var siteListFields = fieldSet(SITE_RECEIPT_FIELDS, SITE_ITEM_FIELDS);
  var legacyFields = fieldSet();
  // WarehouseReceiptType (the detail query) has no documentSubType (Costco rejects it with HTTP 400).
  var detailFields = fieldSet(RECEIPT_FIELDS.filter(function (f) { return f !== 'documentSubType'; }), DETAIL_ITEM_FIELDS);
  // Our own request variants, tried in order when Costco's gateway rejects the request shape.
  var HARD_VARIANTS = [
    { name: 'full fields, MM/DD/YYYY', format: 'MM/DD/YYYY', fields: listFields },
    { name: 'site fields, M/DD/YYYY', format: 'M/DD/YYYY', fields: siteListFields },
    { name: 'site fields, YYYY-MM-DD', format: 'YYYY-MM-DD', fields: siteListFields }
  ];
  // Extra list requests that make sure refund documents are included; dropped once Costco rejects them.
  // No extra refund requests: "all/refund" is an invalid combination, and refund documents already
  // come back in the all/all list.
  var REFUND_VARIANTS = [];
  var rejectedVariants = {};
  var credentialsMode = null;

  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  var MONTH_ABBR = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  /* "2026 Oct–Dec", or "Dec 2025–Feb 2026" across a year. */
  function rangeLabel(start, end) {
    var a = MONTH_ABBR[start.getMonth()];
    var b = MONTH_ABBR[end.getMonth()];
    if (start.getFullYear() !== end.getFullYear()) { return a + ' ' + start.getFullYear() + '\u2013' + b + ' ' + end.getFullYear(); }
    return end.getFullYear() + ' ' + (a === b ? a : a + '\u2013' + b);
  }
  function checkStop() {
    if (window.__cpwStop) { var e = new Error('STOPPED: Stopped by the user.'); e.code = 'STOPPED'; throw e; }
  }
  /* How far back this run goes: about 3 years for a full import, else SINCE, else the lookback setting. */
  function historyStart() {
    var now = new Date();
    if (FULL) { return new Date(now.getFullYear() - MAX_YEARS, now.getMonth(), now.getDate()); }
    var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(SINCE);
    if (m) { return new Date(+m[1], +m[2] - 1, +m[3]); }
    return new Date(now.getFullYear(), now.getMonth() - LOOKBACK_MONTHS, now.getDate());
  }
  /* Full history: lists are gathered first, so details show one progress count for the whole import. */
  var deferred = [];
  var history = { oldest: null, complete: false, chunks: 0 };
  function noteOldest(list) {
    (list || []).forEach(function (r) {
      var d = String((r && (r.transactionDate || r.transactionDateTime)) || '').slice(0, 10);
      if (/^\d{4}-\d{2}-\d{2}$/.test(d) && (!history.oldest || d < history.oldest)) { history.oldest = d; }
    });
  }
  /* Full history: each chunk's receipts are posted as soon as they are listed (lines follow with details). */
  var barePosted = {};
  function postListed(list) {
    var batch = [];
    (list || []).forEach(function (r) {
      if (!r || typeof r !== 'object') { return; }
      var key = receiptKey(r);
      if (barePosted[key] || (r.transactionBarcode && knownSet[String(r.transactionBarcode)])) { return; }
      barePosted[key] = true;
      batch.push(r);
      if (batch.length >= POST_EVERY) { post({ type: 'receipts', receipts: batch }); live.posted += batch.length; batch = []; }
    });
    if (batch.length) { post({ type: 'receipts', receipts: batch }); live.posted += batch.length; }
    postLive(false);
  }
  async function queueOrIngest(list) {
    noteOldest(list);
    live.listed += (list || []).length;
    if (FULL) {
      postListed(list);
      deferred = deferred.concat(list || []);
      return (list || []).length;
    }
    return ingest(list);
  }
  function pad(n) { return (n < 10 ? '0' : '') + n; }
  function addDays(d, n) { return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n); }
  function dayStart(d) { return new Date(d.getFullYear(), d.getMonth(), d.getDate()); }
  function daysBetween(a, b) { return Math.round((dayStart(b).getTime() - dayStart(a).getTime()) / 86400000); }
  function clone(v) { return v === undefined ? undefined : JSON.parse(JSON.stringify(v)); }
  function fmtDate(d, format, suffix) {
    var y = d.getFullYear();
    var m = d.getMonth() + 1;
    var day = d.getDate();
    if (format === 'YYYY-MM-DD') { return y + '-' + pad(m) + '-' + pad(day) + (suffix || ''); }
    var mm = format.indexOf('MM') === 0 ? pad(m) : String(m);
    var dd = format.indexOf('/DD/') > 0 ? pad(day) : String(day);
    return mm + '/' + dd + '/' + y;
  }

  /* ---------- privacy helpers ---------- */
  function scrub(s) {
    return String(s === undefined || s === null ? '' : s)
      .replace(/Bearer\s+\S+/gi, 'Bearer <token>')
      .replace(/[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}/g, '<jwt>')
      .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, '<email>')
      .replace(/\d{8,}/g, '<number>');
  }
  function redactKey(k) {
    return String(k)
      .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, '<id>')
      .replace(/[A-Za-z0-9_.@-]{24,}/g, '<id>')
      .slice(0, 120);
  }
  /* Live progress for Copy diagnostics, sent while the import runs (counts and scrubbed log lines only). */
  var live = {
    runId: String(Date.now()) + '-' + Math.floor(Math.random() * 1e6),
    attempt: ATTEMPT,
    mode: MODE,
    state: 'running',
    strategy: '',
    chunk: '',
    listed: 0,
    posted: 0,
    details: 0,
    detailFailures: 0,
    startedAt: Date.now(),
    lastProgressAt: Date.now(),
    lastLog: []
  };
  var lastLivePost = 0;
  function postLive(force) {
    var now = Date.now();
    if (!force && now - lastLivePost < 3000) { return; }
    lastLivePost = now;
    var snap = {};
    Object.keys(live).forEach(function (k) { snap[k] = live[k]; });
    snap.elapsedMs = now - live.startedAt;
    snap.sinceProgressMs = now - live.lastProgressAt;
    post({ type: 'live', data: snap });
  }
  function progress(msg) {
    msg.type = 'progress';
    live.lastProgressAt = Date.now();
    post(msg);
    postLive(false);
  }
  function log(message) {
    var m = scrub(message).slice(0, 300);
    live.lastLog.push({ t: new Date().toISOString().slice(11, 19), m: m.slice(0, 160) });
    if (live.lastLog.length > 5) { live.lastLog.shift(); }
    post({ type: 'log', message: m });
    postLive(false);
  }

  /* ---------- diagnostics (names and metadata only, never token or cookie values) ---------- */
  var diag = {
    importer: 2,
    path: (function () { try { return location.pathname + (location.hash ? '#' + location.hash.split('?')[0].slice(1, 80) : ''); } catch (e) { return ''; } })(),
    attempt: ATTEMPT,
    captureInstalled: !!window.__cpwCaptureInstalled,
    capturedHeaders: [],
    storage: [],
    tokenKey: null,
    strategies: [],
    trail: [],
    signedOutCues: [],
    http: [],
    graphqlErrors: [],
    gatewayErrors: [],
    request: null,
    replay: null,
    capture: null,
    refundVariants: {},
    siteReceiptsSeen: false
  };
  var mainStatuses = [];
  function trail(strategy, result, detail) {
    if (diag.strategies[diag.strategies.length - 1] !== strategy) { diag.strategies.push(strategy); }
    var entry = { s: strategy, r: result };
    if (detail) { entry.d = scrub(detail).slice(0, 300); }
    if (diag.trail.length < 60) { diag.trail.push(entry); }
  }
  function describeValue(v, depth) {
    if (v === null || v === undefined) { return v === null ? null : '<undefined>'; }
    if (typeof v === 'boolean') { return v; }
    if (typeof v === 'number') { return '<number>'; }
    if (typeof v === 'string') {
      if (detectDate(v)) { return v.slice(0, 40); }
      return /^[A-Za-z_ -]{1,24}$/.test(v) ? v : '<string>';
    }
    if (Array.isArray(v)) { return '<array>'; }
    if (typeof v === 'object' && depth < 2) {
      var out = {};
      Object.keys(v).slice(0, 20).forEach(function (k) { out[redactKey(k)] = describeValue(v[k], depth + 1); });
      return out;
    }
    return '<object>';
  }
  function describeVars(vars) { return describeValue(vars && typeof vars === 'object' ? vars : {}, 0); }

  /* ---------- 1. storage discovery ---------- */
  var JWT_RE = /^[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*$/;
  function b64urlDecode(s) {
    s = String(s).replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) { s += '='; }
    try { return decodeURIComponent(escape(atob(s))); } catch (e) {
      try { return atob(s); } catch (e2) { return null; }
    }
  }
  function jwtPayload(token) {
    var parts = String(token).split('.');
    if (parts.length !== 3) { return null; }
    var json = b64urlDecode(parts[1]);
    if (!json) { return null; }
    try { var p = JSON.parse(json); return p && typeof p === 'object' ? p : null; } catch (e) { return null; }
  }
  function audOf(p) { return Array.isArray(p.aud) ? p.aud[0] : p.aud; }
  function safeGet(key) { try { return localStorage.getItem(key) || ''; } catch (e) { return ''; } }

  function collectCandidates() {
    var cands = [];
    var msalClientId = '';
    function add(token, keyName, kind, clientId, entry) {
      var payload = jwtPayload(token);
      if (!payload) { return; }
      entry.jwt = true;
      entry.iss = String(payload.iss || '').slice(0, 120);
      entry.aud = String(audOf(payload) || '').slice(0, 80);
      entry.exp = payload.exp || null;
      if (payload.exp && payload.exp * 1000 < Date.now() + 60000) { entry.expired = true; return; }
      var origin = (String(payload.iss || '') + ' ' + String(audOf(payload) || '')).toLowerCase();
      var looksCostco = origin.indexOf('costco') >= 0 || origin.indexOf('b2clogin') >= 0 || /idtoken/i.test(keyName);
      if (!looksCostco && !/idtoken|accesstoken/i.test(kind)) { return; }
      var score = 0;
      if (keyName === 'idToken') { score = 5; } else if (/idtoken/i.test(kind)) { score = 4; } else if (/idtoken/i.test(keyName)) { score = 3; } else if (/accesstoken/i.test(kind)) { score = 1; }
      cands.push({ token: token, payload: payload, score: score, clientId: clientId || '', key: entry.store + ':' + entry.key + (kind ? ' (' + kind + ')' : '') });
    }
    function walk(value, keyName, depth, ctx, entry) {
      if (depth > 6 || value === null || value === undefined) { return; }
      if (typeof value === 'string') {
        var v = value.trim();
        if (v.indexOf('Bearer ') === 0) { v = v.slice(7); }
        if (JWT_RE.test(v)) { add(v, keyName, ctx.kind, ctx.clientId, entry); return; }
        if (v.length > 20 && (v[0] === '{' || v[0] === '[')) {
          try { walk(JSON.parse(v), keyName, depth + 1, ctx, entry); } catch (e) { /* not JSON */ }
        }
        return;
      }
      if (Array.isArray(value)) { value.forEach(function (x) { walk(x, keyName, depth + 1, ctx, entry); }); return; }
      if (typeof value === 'object') {
        var kind = value.credentialType ? String(value.credentialType) : ctx.kind;
        var cid = value.clientId || value.client_id || ctx.clientId;
        if (value.credentialType && value.clientId && !msalClientId) { msalClientId = String(value.clientId); entry.msal = true; }
        Object.keys(value).forEach(function (k) { walk(value[k], keyName, depth + 1, { kind: kind, clientId: cid }, entry); });
      }
    }
    [['localStorage', function () { return localStorage; }], ['sessionStorage', function () { return sessionStorage; }]].forEach(function (pair) {
      try {
        var st = pair[1]();
        for (var i = 0; i < st.length; i++) {
          var key = st.key(i);
          var entry = { store: pair[0], key: redactKey(key), jwt: false };
          diag.storage.push(entry);
          walk(st.getItem(key), key, 0, { kind: '', clientId: '' }, entry);
        }
      } catch (e) { diag.storage.push({ store: pair[0], error: String(e && e.name || e).slice(0, 40) }); }
    });
    try {
      String(document.cookie || '').split(';').forEach(function (c) {
        var i = c.indexOf('=');
        if (i <= 0) { return; }
        var name = c.slice(0, i).trim();
        var value = c.slice(i + 1).trim();
        try { value = decodeURIComponent(value); } catch (e) { /* keep raw */ }
        var entry = { store: 'cookie', key: redactKey(name), jwt: false };
        walk(value, name, 0, { kind: '', clientId: '' }, entry);
        if (entry.jwt) { diag.storage.push(entry); }
      });
    } catch (e) { /* cookies unavailable */ }
    cands.sort(function (a, b) { return (b.score - a.score) || ((b.payload.exp || 0) - (a.payload.exp || 0)); });
    return { best: cands[0] || null, msalClientId: msalClientId };
  }

  function storageSession() {
    var found = collectCandidates();
    if (!found.best) { return null; }
    var clientId = safeGet('clientID') || found.best.clientId || found.msalClientId || String(audOf(found.best.payload) || '');
    return { auth: 'Bearer ' + found.best.token, clientId: clientId, source: 'storage', payload: found.best.payload, tokenKey: found.best.key };
  }

  /* ---------- 2. what the site itself sent (recorded by costco_capture.js) ---------- */
  function capStore() { var c = window.__cpwCaptured; return c && typeof c === 'object' ? c : null; }
  function capRequests() { var c = capStore(); return c && Array.isArray(c.requests) ? c.requests.slice() : []; }
  function capResponses() { var c = capStore(); return c && Array.isArray(c.responses) ? c.responses.slice() : []; }
  function headerGet(headers, name) {
    if (!headers) { return undefined; }
    var keys = Object.keys(headers);
    for (var i = 0; i < keys.length; i++) { if (keys[i].toLowerCase() === name) { return headers[keys[i]]; } }
    return undefined;
  }
  function isReceiptOp(req) {
    return !!(req && req.gql && /receipt/i.test(String(req.gql.operationName || '') + ' ' + String(req.gql.query || '')));
  }
  function capturedSession() {
    var cap = capStore();
    if (!cap) { return null; }
    var flat = cap.headers || {};
    diag.capturedHeaders = Object.keys(flat);
    var reqs = capRequests().reverse();
    var best = reqs.filter(function (r) { return isReceiptOp(r) && headerGet(r.headers, 'costco-x-authorization'); })[0] ||
      reqs.filter(function (r) { return r.gql && headerGet(r.headers, 'costco-x-authorization'); })[0] || null;
    var h = best ? best.headers : {};
    var auth = headerGet(h, 'costco-x-authorization') || flat['costco-x-authorization'];
    if (!auth) { return null; }
    return {
      auth: auth,
      clientId: headerGet(h, 'costco-x-wcs-clientid') || flat['costco-x-wcs-clientid'] || safeGet('clientID'),
      identifier: headerGet(h, 'client-identifier') || flat['client-identifier'],
      env: headerGet(h, 'costco.env') || flat['costco.env'],
      service: headerGet(h, 'costco.service') || flat['costco.service'],
      extraHeaders: best ? best.headers : null,
      source: 'captured',
      tokenKey: 'captured:costco-x-authorization'
    };
  }

  /* ---------- dates inside the site's variables ---------- */
  function detectDate(s) {
    if (typeof s !== 'string' || s.length > 40) { return null; }
    var m = /^(\d{4})-(\d{2})-(\d{2})([T ].*)?$/.exec(s);
    if (m) { return { date: new Date(+m[1], +m[2] - 1, +m[3]), kind: 'iso', suffix: m[4] || '' }; }
    m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(s);
    if (m && +m[1] >= 1 && +m[1] <= 12 && +m[2] >= 1 && +m[2] <= 31) {
      return { date: new Date(+m[3], +m[1] - 1, +m[2]), kind: 'us', month: m[1], day: m[2], suffix: '' };
    }
    return null;
  }
  function getPath(obj, path) { return path.reduce(function (o, k) { return o && o[k]; }, obj); }
  function setPath(obj, path, value) {
    var o = obj;
    for (var i = 0; i < path.length - 1; i++) { o = o[path[i]]; }
    o[path[path.length - 1]] = value;
  }
  /* Finds the start/end date variables (any names, top level or one object deep) and their format. */
  function dateSlots(vars) {
    var slots = [];
    (function visit(obj, path, depth) {
      Object.keys(obj).forEach(function (k) {
        var v = obj[k];
        var p = path.concat([k]);
        if (typeof v === 'string') {
          var d = detectDate(v);
          if (d) { slots.push({ path: p, name: p.join('.'), info: d }); }
        } else if (v && typeof v === 'object' && !Array.isArray(v) && depth < 2) {
          visit(v, p, depth + 1);
        }
      });
    })(vars && typeof vars === 'object' ? vars : {}, [], 0);
    if (slots.length < 2) { return null; }
    var startRe = /start|from|begin|min|after|since/i;
    var endRe = /end|(^|\.)to$|until|max|before|through|thru/i;
    var start = slots.filter(function (s) { return startRe.test(s.path[s.path.length - 1]); })[0];
    var end = slots.filter(function (s) { return s !== start && endRe.test(s.path[s.path.length - 1]); })[0];
    if (!start || !end) {
      var sorted = slots.slice(0, 2).sort(function (a, b) { return a.info.date.getTime() - b.info.date.getTime(); });
      start = sorted[0];
      end = sorted[1];
    }
    if (end.info.date.getTime() < start.info.date.getTime()) { var t = start; start = end; end = t; }
    var format;
    if (start.info.kind === 'iso') {
      format = { kind: 'iso', label: 'YYYY-MM-DD' + (start.info.suffix ? start.info.suffix.replace(/\d/g, '0') : '') };
    } else {
      format = { kind: 'us', monthPad: padding([start.info.month, end.info.month]), dayPad: padding([start.info.day, end.info.day]) };
    }
    return { start: start, end: end, format: format, spanDays: Math.max(1, daysBetween(start.info.date, end.info.date) + 1) };
  }
  /* Padding is only certain when a sample has a 1-digit value (unpadded) or a leading zero (padded). */
  function padding(list) {
    if (list.some(function (x) { return x.length === 1; })) { return false; }
    if (list.some(function (x) { return x[0] === '0'; })) { return true; }
    return null;
  }
  function formatLabel(f) {
    if (f.kind === 'iso') { return f.label; }
    return (f.monthPad === false ? 'M' : 'MM') + '/' + (f.dayPad === false ? 'D' : 'DD') + '/YYYY' +
      (f.monthPad === null || f.dayPad === null ? ' (padding inferred)' : '');
  }

  /* ---------- receipts inside any response ---------- */
  function receiptLike(o) {
    return !!(o && typeof o === 'object' && !Array.isArray(o) &&
      (o.transactionBarcode || o.transactionDateTime || o.transactionDate || Array.isArray(o.itemArray)));
  }
  /* Returns every receipts array found (null when the response has no receipts list at all). */
  function findReceipts(json) {
    var found = null;
    (function visit(v, depth) {
      if (!v || typeof v !== 'object' || depth > 6) { return; }
      if (Array.isArray(v)) { v.forEach(function (x) { visit(x, depth + 1); }); return; }
      Object.keys(v).forEach(function (k) {
        var x = v[k];
        if (/^receipts?(list|array)?$/i.test(k) && (Array.isArray(x) || x === null)) {
          found = (found || []).concat((x || []).filter(function (r) { return r && typeof r === 'object'; }));
          return;
        }
        if (k === 'itemArray' || k === 'tenderArray' || k === 'couponArray') { return; }
        visit(x, depth + 1);
      });
    })(json && json.data !== undefined ? json.data : json, 0);
    return found;
  }
  function hasData(json) {
    return !!(json && json.data && typeof json.data === 'object' && Object.keys(json.data).some(function (k) { return json.data[k]; }));
  }

  /* ---------- membership card hint (used only to pick the owner of shared household receipts) ---------- */
  var CARD_RE = /^\d{10,14}$/;
  function memberHint(storage) {
    function fromObject(obj, depth) {
      if (!obj || typeof obj !== 'object' || depth > 4) { return null; }
      var keys = Object.keys(obj);
      for (var i = 0; i < keys.length; i++) {
        var v = obj[keys[i]];
        if (/member(ship)?(number|no|num|id)?$|membershipcard/i.test(keys[i]) && CARD_RE.test(String(v))) { return String(v); }
        if (v && typeof v === 'object') { var nested = fromObject(v, depth + 1); if (nested) { return nested; } }
      }
      return null;
    }
    if (storage && storage.payload) { var fromToken = fromObject(storage.payload, 0); if (fromToken) { return fromToken; } }
    var stores = [];
    try { stores.push(localStorage); } catch (e) { /* ignore */ }
    try { stores.push(sessionStorage); } catch (e) { /* ignore */ }
    for (var s = 0; s < stores.length; s++) {
      try {
        for (var i = 0; i < stores[s].length; i++) {
          var key = stores[s].key(i);
          if (!/member|card/i.test(key)) { continue; }
          var raw = String(stores[s].getItem(key) || '').trim();
          if (CARD_RE.test(raw)) { return raw; }
          if (raw[0] === '{') { try { var hit = fromObject(JSON.parse(raw), 0); if (hit) { return hit; } } catch (e) { /* not JSON */ } }
        }
      } catch (e) { /* ignore */ }
    }
    return null;
  }

  /* ---------- page cues: signed out, the Orders link, the Warehouse tab ---------- */
  function signedOutCues() {
    var cues = [];
    try {
      var path = String(location.pathname || '').toLowerCase();
      if (/logonform|\/login|\/signin/.test(path)) { cues.push('url'); }
      if (document.querySelector && document.querySelector('input[type="password"]')) { cues.push('password-field'); }
      var text = String((document.body && document.body.innerText) || '').slice(0, 20000);
      if (/sign\s*in\s*\/\s*register/i.test(text)) { cues.push('sign-in-register'); }
    } catch (e) { /* ignore */ }
    return cues;
  }
  function ordersLink() {
    try {
      var links = document.querySelectorAll ? document.querySelectorAll('a[href]') : [];
      var byText = null;
      for (var i = 0; i < links.length; i++) {
        var href = links[i].href || (links[i].getAttribute && links[i].getAttribute('href')) || '';
        if (/ordersandpurchases|orders-and-purchases|orderstatuscmd/i.test(href)) { return href; }
        var text = String(links[i].innerText || links[i].textContent || '');
        if (!byText && /^https:\/\/www\.costco\.com\//.test(href) && /orders\s*(&|and)\s*purchases/i.test(text)) { byText = href; }
      }
      if (byText) { return byText; }
    } catch (e) { /* ignore */ }
    return null;
  }
  function clickWarehouseTab() {
    try {
      var els = document.querySelectorAll ? document.querySelectorAll('[role="tab"], [role="tablist"] button, [role="tablist"] a, button') : [];
      for (var i = 0; i < els.length; i++) {
        var text = String(els[i].innerText || els[i].textContent || '').replace(/\s+/g, ' ').trim();
        if (text.length < 40 && /^(in[-\s]?)?warehouse( receipts| purchases)?$/i.test(text) && typeof els[i].click === 'function') {
          els[i].click();
          return true;
        }
      }
    } catch (e) { /* ignore */ }
    return false;
  }

  /* ---------- HTTP ---------- */
  function errorWith(code, message, extra) {
    var e = new Error(code + ': ' + message);
    e.code = code;
    if (extra) { Object.keys(extra).forEach(function (k) { e[k] = extra[k]; }); }
    return e;
  }
  function gatewayInfo(json, text) {
    var sm = json && json.context && json.context.statusMessage;
    var descr = sm && (sm.descr || sm.description || sm.message);
    if (!descr && json && typeof json === 'object') {
      descr = json.descr || json.description || json.message || json.error || (json.errors && json.errors[0] && json.errors[0].message);
    }
    if (descr && typeof descr !== 'string') { descr = JSON.stringify(descr); }
    return {
      statusCode: sm && sm.statusCode ? scrub(sm.statusCode).slice(0, 80) : undefined,
      errorCode: sm && sm.errorCode ? scrub(sm.errorCode).slice(0, 40) : undefined,
      descr: scrub(descr || text || '').slice(0, 500)
    };
  }
  var REQUEST_TIMEOUT_MS = 30000;
  /* Every network wait ends: a request that hangs becomes a visible TIMEOUT error, never a silent stall. */
  function withTimeout(promise, ms, what) {
    return new Promise(function (resolve, reject) {
      var done = false;
      var timer = setTimeout(function () {
        if (!done) { done = true; reject(errorWith('TIMEOUT', what + ' took longer than ' + Math.round(ms / 1000) + ' s')); }
      }, ms);
      promise.then(function (v) { if (!done) { done = true; clearTimeout(timer); resolve(v); } },
        function (e) { if (!done) { done = true; clearTimeout(timer); reject(e); } });
    });
  }
  async function send(url, init, via) {
    var resp = await withTimeout(rawFetch.call(window, url, init), REQUEST_TIMEOUT_MS, (via || 'request'));
    if (diag.http.length < 60) { diag.http.push(resp.status); }
    if (via !== 'refund-variant') { mainStatuses.push(resp.status); }
    var text = await withTimeout(resp.text(), REQUEST_TIMEOUT_MS, (via || 'request') + ' body');
    var json = null;
    try { json = JSON.parse(text); } catch (e) { json = null; }
    if (resp.status < 200 || resp.status >= 300) {
      var info = gatewayInfo(json, text);
      var prev = diag.gatewayErrors[diag.gatewayErrors.length - 1];
      if (prev && prev.status === resp.status && prev.statusCode === info.statusCode && prev.descr === info.descr) {
        prev.count = (prev.count || 1) + 1;
        if (prev.via.indexOf(via) < 0) { prev.via += ',' + via; }
      } else if (diag.gatewayErrors.length < 8) {
        diag.gatewayErrors.push({ via: via, status: resp.status, statusCode: info.statusCode, errorCode: info.errorCode, descr: info.descr });
      }
      throw errorWith('HTTP_' + resp.status, [info.statusCode, info.descr].filter(Boolean).join(' ').slice(0, 200), { status: resp.status, body: String(text || '').slice(0, 8000) });
    }
    if (!json) { throw errorWith('BAD_RESPONSE', 'HTTP ' + resp.status + ' returned non-JSON: ' + scrub(text).slice(0, 160)); }
    return json;
  }
  function noteGraphqlErrors(json) {
    (json.errors || []).forEach(function (x) {
      if (diag.graphqlErrors.length < 10) { diag.graphqlErrors.push(scrub((x && x.message) || '').slice(0, 200)); }
    });
  }

  /* ---------- the site's own requests, replayed ---------- */
  function replayHeaders(req) {
    var headers = {};
    Object.keys(req.headers || {}).forEach(function (k) { if (!FORBIDDEN_HEADER.test(k)) { headers[k] = req.headers[k]; } });
    return headers;
  }
  async function sendCaptured(req, vars, via) {
    var body;
    try { body = JSON.parse(req.body); } catch (e) { body = { query: req.gql.query, operationName: req.gql.operationName }; }
    body.variables = vars;
    var init = { method: req.method || 'POST', headers: replayHeaders(req), body: JSON.stringify(body) };
    if (req.credentials) { init.credentials = req.credentials; }
    var json = await send(req.url, init, via);
    if (json.errors && json.errors.length) {
      noteGraphqlErrors(json);
      if (!hasData(json)) { throw errorWith('GRAPHQL', json.errors.map(function (x) { return x && x.message; }).join('; ').slice(0, 300)); }
    }
    return json;
  }
  function capturedListRequest() {
    var reqs = capRequests().reverse();
    for (var i = 0; i < reqs.length; i++) {
      var r = reqs[i];
      if (!isReceiptOp(r) || !r.body) { continue; }
      var slots = dateSlots(r.gql.variables);
      if (slots) { return { req: r, slots: slots }; }
    }
    return null;
  }
  function capturedDetailRequest() {
    var reqs = capRequests().reverse();
    for (var i = 0; i < reqs.length; i++) {
      var r = reqs[i];
      if (!isReceiptOp(r) || !r.body) { continue; }
      var vars = r.gql.variables || {};
      var keys = Object.keys(vars);
      for (var k = 0; k < keys.length; k++) {
        var v = vars[keys[k]];
        if (typeof v === 'string' && (/barcode/i.test(keys[k]) || /^\d{15,}$/.test(v))) { return { req: r, path: [keys[k]] }; }
      }
    }
    return null;
  }

  /* ---------- our own (hardcoded) queries ---------- */
  var session = null;
  var storageCached = null;
  function hardHeaders() {
    var headers = {
      'Content-Type': 'application/json-patch+json',
      'Costco.Env': session.env || 'ecom',
      'Costco.Service': session.service || 'restOrders',
      'Costco-X-Wcs-Clientid': session.clientId || '',
      'Client-Identifier': session.identifier || CLIENT_IDENTIFIER
    };
    if (session.auth) { headers['Costco-X-Authorization'] = session.auth; }
    // Copy the rest of the site's own receipts request headers (its values win, our names stay).
    if (session.extraHeaders) {
      Object.keys(session.extraHeaders).forEach(function (k) {
        if (FORBIDDEN_HEADER.test(k)) { return; }
        var existing = Object.keys(headers).filter(function (h) { return h.toLowerCase() === k.toLowerCase(); })[0];
        headers[existing || k] = session.extraHeaders[k];
      });
    }
    return headers;
  }
  function selection(fields) {
    return fields.receipt.join(' ') + (fields.item.length ? ' itemArray { ' + fields.item.join(' ') + ' }' : '');
  }
  function listQueryWithCounts(f) {
    return 'query receiptsWithCounts($startDate: String!, $endDate: String!, $documentType: String!, $documentSubType: String!) ' +
      '{ receiptsWithCounts(startDate: $startDate, endDate: $endDate, documentType: $documentType, documentSubType: $documentSubType) ' +
      '{ receipts { ' + selection(f) + ' } } }';
  }
  function listQueryLegacy(f) {
    return 'query receipts($startDate: String!, $endDate: String!) { receipts(startDate: $startDate, endDate: $endDate) { ' +
      selection(f) + ' } }';
  }
  function detailQuery(f) {
    return 'query receiptsWithCounts($barcode: String!, $documentType: String!) ' +
      '{ receiptsWithCounts(barcode: $barcode, documentType: $documentType) { receipts { ' + selection(f) + ' } } }';
  }

  async function gql(query, variables, via) {
    var init = { method: 'POST', headers: hardHeaders(), body: JSON.stringify({ query: query, variables: variables }) };
    if (credentialsMode) { init.credentials = credentialsMode; }
    try {
      return await send(ENDPOINT, init, via || 'hardcoded');
    } catch (e) {
      /* A network (CORS) failure of the cookie-less form: retry once with cookies, like the Orders page. */
      if (!e.code && !credentialsMode) {
        credentialsMode = 'include';
        return gql(query, variables, via);
      }
      throw e;
    }
  }

  /* Gateway errors arrive as JSON inside JSON inside JSON: undo the escaping before reading them. */
  function unescapeDeep(text) {
    var t = String(text || '');
    for (var i = 0; i < 4; i++) {
      var next = t.replace(/\\+u0027/g, "'").replace(/\\u0027/g, "'").replace(/\\+"/g, '"').replace(/\\+'/g, "'");
      if (next === t) { break; }
      t = next;
    }
    return t.replace(/\u0027/g, "'");
  }
  /* Every "Cannot query field 'X' on type 'Y'" in an error text, as field names. */
  function missingFields(text) {
    var out = [];
    var re = /Cannot query field\s*["']?(\w+)["']?(?:\s*on type\s*["']?(\w+)["']?)?/gi;
    var t = unescapeDeep(text);
    var m;
    while ((m = re.exec(t)) !== null) { if (out.indexOf(m[1]) < 0) { out.push(m[1]); } }
    return out;
  }
  function dropFields(fields, names, tried) {
    var removed = false;
    names.forEach(function (f) {
      if (tried[f]) { return; }
      tried[f] = true;
      if (f === 'itemArray') { fields.item = []; removed = true; return; }
      var i = fields.receipt.indexOf(f);
      if (i >= 0) { fields.receipt.splice(i, 1); removed = true; }
      var j = fields.item.indexOf(f);
      if (j >= 0) { fields.item.splice(j, 1); removed = true; }
    });
    return removed;
  }

  /* Runs a query; when Costco's schema no longer has a field, drop it and retry (also for HTTP 400 gateway faults). */
  async function gqlAdaptive(build, variables, fields, via) {
    var tried = {};
    for (var attempt = 0; attempt < 15; attempt++) {
      var json;
      try {
        json = await gql(build(fields), variables, via);
      } catch (e) {
        if (e && e.status === 400 && dropFields(fields, missingFields(e.body || e.message), tried)) {
          log((via || 'query') + ': dropped a field Costco does not have, retrying.');
          continue;
        }
        throw e;
      }
      if (!json.errors || !json.errors.length) { return json; }
      var removed = dropFields(fields, missingFields(JSON.stringify(json.errors)), tried);
      noteGraphqlErrors(json);
      if (!removed) {
        if (hasData(json)) { return json; }
        throw errorWith('GRAPHQL', json.errors.map(function (x) { return x && x.message; }).join('; ').slice(0, 300));
      }
    }
    throw errorWith('GRAPHQL', 'Too many schema mismatches; Costco may have changed its receipts API.');
  }
  function countsList(json) {
    var rwc = json.data && json.data.receiptsWithCounts;
    if (!rwc || !Array.isArray(rwc.receipts)) {
      if (rwc && rwc.receipts === null) { return []; }
      throw errorWith('SHAPE', 'data.receiptsWithCounts.receipts is missing.');
    }
    return rwc.receipts;
  }

  /* Extra requests for refund documents; a variant Costco rejects is never asked again. */
  async function refundExtras(baseVars, run) {
    var out = [];
    if (!baseVars || typeof baseVars !== 'object' || !Object.prototype.hasOwnProperty.call(baseVars, 'documentSubType')) { return out; }
    for (var i = 0; i < REFUND_VARIANTS.length; i++) {
      var v = REFUND_VARIANTS[i];
      if (rejectedVariants[v.name]) { continue; }
      var vars = Object.assign({}, baseVars, v.vars);
      try {
        var list = await run(vars);
        out = out.concat(list || []);
        var prev = diag.refundVariants[v.name];
        var count = (prev && prev.receipts) || 0;
        diag.refundVariants[v.name] = { status: 'accepted', receipts: count + (list || []).length };
      } catch (e) {
        rejectedVariants[v.name] = true;
        diag.refundVariants[v.name] = { status: 'rejected', reason: scrub(String(e && e.message || e)).slice(0, 160) };
      }
    }
    return out;
  }

  function noteOurRequest(variant, vars) {
    var r = diag.request || { operation: 'receiptsWithCounts', variantsTried: [] };
    r.variableNames = Object.keys(vars);
    r.dateFormat = variant ? variant.format : r.dateFormat;
    r.example = describeVars(vars);
    r.headerNames = Object.keys(hardHeaders());
    r.tokenKey = session.tokenKey || session.source;
    if (variant && r.variantsTried.indexOf(variant.name) < 0) { r.variantsTried.push(variant.name); }
    diag.request = r;
  }

  function makeHardState() { return { mode: 'counts', variant: 0, ok: false }; }
  async function hardRange(state, start, end) {
    while (state.mode === 'counts') {
      var variant = HARD_VARIANTS[state.variant];
      var vars = { startDate: fmtDate(start, variant.format), endDate: fmtDate(end, variant.format), documentType: 'all', documentSubType: 'all' };
      noteOurRequest(variant, vars);
      try {
        var list = countsList(await gqlAdaptive(listQueryWithCounts, vars, variant.fields));
        state.ok = true;
        var extras = await refundExtras(vars, async function (v) {
          return countsList(await gqlAdaptive(listQueryWithCounts, v, variant.fields, 'refund-variant'));
        });
        return list.concat(extras);
      } catch (e) {
        var msg = String((e && e.message) || e);
        if (state.ok || e.status === 401 || e.status === 403 || /NOT_SIGNED_IN|NO_SESSION/.test(msg)) { throw e; }
        state.variant++;
        log('receiptsWithCounts (' + variant.name + ') failed: ' + msg.slice(0, 200));
        if (state.variant >= HARD_VARIANTS.length) { state.mode = 'legacy'; }
      }
    }
    var lvars = { startDate: fmtDate(start, 'MM/DD/YYYY'), endDate: fmtDate(end, 'MM/DD/YYYY') };
    if (diag.request) { diag.request.legacy = true; }
    var legacy = await gqlAdaptive(listQueryLegacy, lvars, legacyFields);
    if (!legacy.data || !Array.isArray(legacy.data.receipts)) {
      throw errorWith('SHAPE', 'Neither receiptsWithCounts nor receipts returned a list.');
    }
    state.ok = true;
    return legacy.data.receipts;
  }
  /*
   * Our own query in 92-day chunks (the site's own size) from fromEnd back to the start. A full import
   * stops after 2 empty chunks in a row, when Costco rejects older dates, or about 3 years back.
   */
  async function hardcodedAll(fromEnd) {
    var state = makeHardState();
    var limit = historyStart();
    var end = dayStart(fromEnd || new Date());
    var count = 0;
    var empty = 0;
    var steps = Math.max(1, Math.ceil((daysBetween(limit, end) + 1) / CHUNK_DAYS));
    for (var i = 0; end.getTime() >= limit.getTime() && i < MAX_REPLAY_PAGES; i++) {
      var start = addDays(end, -(CHUNK_DAYS - 1));
      if (start.getTime() < limit.getTime()) { start = limit; }
      checkStop();
      live.chunk = rangeLabel(start, end);
      progress({ message: 'Finding receipts\u2026 ' + live.chunk, step: i + 1, steps: steps });
      var list;
      try {
        list = await hardRange(state, start, end);
      } catch (e) {
        // Older dates rejected after earlier chunks worked: that is the end of the history Costco keeps.
        if (FULL && state.ok && e.status !== 401 && e.status !== 403) { history.complete = true; log('Older receipts not available: ' + String(e.message || e).slice(0, 120)); break; }
        throw e;
      }
      history.chunks++;
      count += await queueOrIngest(list);
      empty = list.length ? 0 : empty + 1;
      if (FULL && empty >= EMPTY_CHUNKS_TO_STOP) { history.complete = true; break; }
      end = addDays(start, -1);
      await sleep(300);
    }
    if (FULL && end.getTime() < limit.getTime()) { history.complete = true; }
    return { ok: true, count: count };
  }

  /* ---------- receipt details ---------- */
  async function fetchDetail(r) {
    var barcode = r.transactionBarcode;
    var det = capturedDetailRequest();
    if (det) {
      try {
        var vars = clone(det.req.gql.variables) || {};
        setPath(vars, det.path, String(barcode));
        var list = findReceipts(await sendCaptured(det.req, vars, 'detail-replay')) || [];
        var hit = list.filter(function (x) { return x && x.transactionBarcode === barcode; })[0] || list[0];
        if (hit) { return hit; }
      } catch (e) {
        log('Site detail request failed for ' + barcode + ': ' + String(e.message || e).slice(0, 120));
      }
    }
    if (!session) { session = capturedSession() || storageCached; }
    if (!session) { return null; }
    var json = await gqlAdaptive(detailQuery, { barcode: barcode, documentType: 'warehouse' }, detailFields, 'detail');
    var rwc = json.data && json.data.receiptsWithCounts;
    var receipts = (rwc && Array.isArray(rwc.receipts) && rwc.receipts) || [];
    return receipts.filter(function (x) { return x && x.transactionBarcode === barcode; })[0] || receipts[0] || null;
  }
  function needsDetail(r) {
    // Costco.com orders carry their lines already; gas receipts need details for the fuel lines too.
    if (r.channel === 'online') { return false; }
    if (!Array.isArray(r.itemArray)) { return true; }
    if (r.itemArray.length === 0) { return (Number(r.totalItemCount) || 0) !== 0; }
    // The site's list query may ask for item numbers only.
    return r.itemArray.some(function (it) {
      return it && typeof it === 'object' && it.amount === undefined && it.itemDescription01 === undefined;
    });
  }
  /* Detail adds lines; the list entry keeps its identity (refunds stay refunds, negative totals stay). */
  var IDENTITY = ['transactionBarcode', 'total', 'transactionType', 'documentType', 'documentSubType', 'receiptType',
    'transactionDate', 'transactionDateTime', 'warehouseNumber'];
  function mergeDetail(r, d) {
    var merged = Object.assign({}, r, d);
    IDENTITY.forEach(function (k) { if (r[k] !== undefined && r[k] !== null && r[k] !== '') { merged[k] = r[k]; } });
    if (!Array.isArray(d.itemArray) && Array.isArray(r.itemArray)) { merged.itemArray = r.itemArray; }
    return merged;
  }

  /* ---------- posting ---------- */
  var seen = {};
  var total = 0;
  var detailFailures = 0;
  var failedDetail = [];
  function receiptKey(r) {
    return r.transactionBarcode ? 'b:' + r.transactionBarcode
      : 'k:' + [r.transactionDateTime, r.transactionDate, r.warehouseNumber, r.registerNumber, r.transactionNumber, r.total].join('|');
  }
  /* Posts new receipts untouched (refunds, negative and price adjustment lines included). */
  function isRefundDoc(r) {
    return /refund|return/i.test([r && r.transactionType, r && r.documentType, r && r.documentSubType, r && r.receiptType].join(' '));
  }
  var knownSkipped = 0;
  var detailsFetched = 0;
  var POST_EVERY = 10;
  function dateOf(r) { return String((r && (r.transactionDate || r.transactionDateTime)) || ''); }
  async function ingest(list) {
    var batch = [];
    var posted = 0;
    // Refund receipts first (their details show claimed adjustments), then the newest first.
    list = (list || []).slice().sort(function (a, b) {
      return ((isRefundDoc(b) ? 1 : 0) - (isRefundDoc(a) ? 1 : 0)) || (dateOf(b) < dateOf(a) ? -1 : dateOf(b) > dateOf(a) ? 1 : 0);
    });
    var todo = list.filter(function (r) { return r && typeof r === 'object' && !seen[receiptKey(r)] && !knownSet[String(r.transactionBarcode)]; });
    for (var k = 0; k < list.length; k++) {
      var r = list[k];
      if (!r || typeof r !== 'object') { continue; }
      checkStop();
      var key = receiptKey(r);
      if (seen[key]) { continue; }
      seen[key] = true;
      // Saved before with priced lines: nothing to add (this is what lets a long import resume).
      if (r.transactionBarcode && knownSet[String(r.transactionBarcode)]) { knownSkipped++; continue; }
      var changed = false;
      if (needsDetail(r) && r.transactionBarcode) {
        var year = dateOf(r).slice(0, 4);
        progress({ message: 'Importing ' + (year ? year + '… ' : '') + (batch.length + posted + 1) + '/' + todo.length + ' receipts', step: batch.length + posted + 1, steps: todo.length });
        try {
          var detail = await fetchDetail(r);
          if (detail) { r = mergeDetail(r, detail); detailsFetched++; live.details++; changed = true; }
          await sleep(1000 + Math.floor(Math.random() * 500));
        } catch (de) {
          detailFailures++;
          live.detailFailures++;
          failedDetail.push(r);
          log('Detail failed for ' + r.transactionBarcode + ': ' + String(de.message || de).slice(0, 160));
        }
      }
      // Already posted when it was listed and nothing new arrived: don't send it twice.
      if (barePosted[key] && !changed) { continue; }
      batch.push(r);
      live.posted++;
      // Posted in small batches so the app saves progress as it goes.
      if (batch.length >= POST_EVERY) {
        post({ type: 'receipts', receipts: batch });
        posted += batch.length;
        batch = [];
      }
    }
    if (batch.length) { post({ type: 'receipts', receipts: batch }); }
    total += posted + batch.length;
    return posted + batch.length;
  }

  /* ---------- visible-page detail fallback ----------
   * When Costco rejects our detail requests, the Orders page itself can still open a receipt: click its
   * "View receipt" button so the site loads the detail with its own tokens, then read the captured
   * response. One receipt at a time, spaced out, and it stops on any challenge or sign-in wall. */
  var UI_DETAIL_MAX = 12;
  var UI_WAIT_MS = 10000;
  var UI_GAP_MS = 2000;
  var UI_RECENT_DAYS = 35;
  var CHALLENGE = /captcha|are you a robot|access denied|pardon our interruption|queue-it|you are now in line|unusual traffic|verify you are human|request unsuccessful/i;
  var MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];
  var RECEIPT_BUTTON = /^(view\s*(receipt|details|order details)|receipt\s*details|see\s*receipt)$/i;

  function receiptDay(r) {
    var m = /(\d{4})-(\d{2})-(\d{2})/.exec(String(r.transactionDate || r.transactionDateTime || ''));
    if (m) { return new Date(+m[1], +m[2] - 1, +m[3]); }
    var u = /(\d{1,2})\/(\d{1,2})\/(\d{4})/.exec(String(r.transactionDate || r.transactionDateTime || ''));
    return u ? new Date(+u[3], +u[1] - 1, +u[2]) : null;
  }
  function uiEligible(r) {
    if (!r || NON_MERCH.test([r.receiptType, r.documentType].join(' '))) { return false; }
    if (isRefundDoc(r)) { return true; }
    var d = receiptDay(r);
    return !!d && daysBetween(d, new Date()) <= UI_RECENT_DAYS;
  }
  function onOrdersPage() { return /ordersandpurchases/i.test(String(location.href || '') + String(location.hash || '')); }
  function textOf(el) { return String((el && (el.innerText || el.textContent)) || '').replace(/\s+/g, ' ').trim(); }
  function attr(el, name) { try { return String((el.getAttribute && el.getAttribute(name)) || ''); } catch (e) { return ''; } }
  function visible(el) {
    try { if (el.getClientRects && el.getClientRects().length === 0) { return false; } } catch (e) { /* assume visible */ }
    return true;
  }
  function datesIn(text) {
    var out = [];
    var m;
    var us = /\b(\d{1,2})\/(\d{1,2})\/(\d{4}|\d{2})\b/g;
    while ((m = us.exec(text))) { var y = +m[3]; if (y < 100) { y += 2000; } out.push(new Date(y, +m[1] - 1, +m[2]).getTime()); }
    var words = /\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2}),?\s+(\d{4})\b/gi;
    while ((m = words.exec(text))) { out.push(new Date(+m[3], MONTHS.indexOf(m[1].toLowerCase()), +m[2]).getTime()); }
    return out;
  }
  function centsIn(text) {
    var out = [];
    var m;
    var re = /\$\s?\(?-?([\d,]+\.\d{2})/g;
    while ((m = re.exec(text))) { out.push(Math.round(parseFloat(m[1].replace(/,/g, '')) * 100)); }
    return out;
  }
  function receiptButtons() {
    var els = document.querySelectorAll ? document.querySelectorAll('button, a, [role="button"]') : [];
    var out = [];
    for (var i = 0; i < els.length; i++) {
      var ok = RECEIPT_BUTTON.test(textOf(els[i])) || /view\s*receipt/i.test(attr(els[i], 'aria-label'));
      if (ok && typeof els[i].click === 'function' && visible(els[i])) { out.push(els[i]); }
    }
    return out;
  }
  /* The closest container with a date and an amount; null when it already holds another receipt's button. */
  function rowOf(button, all) {
    var el = button.parentElement;
    for (var depth = 0; el && depth < 8; depth++, el = el.parentElement) {
      var t = textOf(el);
      if (datesIn(t).length && centsIn(t).length) {
        var others = all.filter(function (b) { return b !== button && typeof el.contains === 'function' && el.contains(b); });
        return others.length ? null : t;
      }
    }
    return null;
  }
  function findReceiptButton(r) {
    var day = receiptDay(r);
    if (!day) { return { reason: 'no-date' }; }
    var cents = Math.round(Math.abs(Number(r.total) || 0) * 100);
    var all = receiptButtons();
    if (!all.length) { return { reason: 'no-buttons' }; }
    var best = [];
    var bestScore = 0;
    all.forEach(function (b) {
      var text = rowOf(b, all);
      if (!text || datesIn(text).indexOf(day.getTime()) < 0) { return; }
      var score = 1;
      if (cents && centsIn(text).indexOf(cents) >= 0) { score += 2; }
      if (r.warehouseName && text.toUpperCase().indexOf(String(r.warehouseName).toUpperCase()) >= 0) { score += 1; }
      if (isRefundDoc(r) === /refund|return/i.test(text)) { score += 1; }
      if (score > bestScore) { bestScore = score; best = [b]; } else if (score === bestScore) { best.push(b); }
    });
    if (!best.length) { return { reason: 'not-listed' }; }
    if (best.length > 1) { return { reason: 'ambiguous' }; }
    return { button: best[0] };
  }
  function capturedDetailFor(r, since) {
    var resps = capResponses().filter(function (x) { return (x.at || 0) >= since; });
    for (var i = resps.length - 1; i >= 0; i--) {
      var list = findReceipts(resps[i].json) || [];
      var withLines = list.filter(function (x) { return x && Array.isArray(x.itemArray) && x.itemArray.length && !needsDetail(x); });
      var hit = withLines.filter(function (x) { return x.transactionBarcode === r.transactionBarcode; })[0];
      if (hit) { return hit; }
      if (withLines.length === 1 && !withLines[0].transactionBarcode) { return withLines[0]; }
    }
    return null;
  }
  function closeReceipt() {
    try {
      var els = document.querySelectorAll ? document.querySelectorAll('button, [role="button"], a') : [];
      for (var i = els.length - 1; i >= 0; i--) {
        var ok = /^close\b/i.test(attr(els[i], 'aria-label')) || /^(close|\u00d7|\u2715|done)$/i.test(textOf(els[i]));
        if (ok && visible(els[i]) && typeof els[i].click === 'function') { els[i].click(); return true; }
      }
      if (typeof KeyboardEvent === 'function' && document.dispatchEvent) {
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
      }
    } catch (e) { /* ignore */ }
    return false;
  }
  function challenged() {
    if (signedOutCues().length) { return true; }
    try {
      var text = String((document.body && document.body.innerText) || '').slice(0, 4000);
      return CHALLENGE.test(document.title || '') || CHALLENGE.test(text);
    } catch (e) { return false; }
  }
  async function uiDetails() {
    var todo = failedDetail.filter(uiEligible).sort(function (a, b) {
      var ra = isRefundDoc(a) ? 1 : 0;
      var rb = isRefundDoc(b) ? 1 : 0;
      if (ra !== rb) { return rb - ra; }
      return ((receiptDay(b) || 0) - (receiptDay(a) || 0));
    }).slice(0, UI_DETAIL_MAX);
    if (!todo.length) { return; }
    var ui = diag.uiDetail = { tried: todo.length, clicked: 0, filled: 0, notListed: 0, ambiguous: 0, noResponse: 0, stopped: null };
    if (!onOrdersPage()) { ui.stopped = 'not-orders-page'; trail('ui-detail', 'skip', 'not on the Orders page'); return; }
    if (!receiptButtons().length && clickWarehouseTab()) { await sleep(2500); }
    var filled = [];
    for (var i = 0; i < todo.length; i++) {
      if (challenged()) {
        ui.stopped = 'challenge';
        progress({ message: 'Costco needs you to continue.' });
        break;
      }
      var r = todo[i];
      progress({ message: 'Opening receipt ' + (i + 1) + ' of ' + todo.length + '…', step: i + 1, steps: todo.length });
      var found = findReceiptButton(r);
      if (!found.button) {
        if (found.reason === 'ambiguous') { ui.ambiguous++; } else { ui.notListed++; }
        continue;
      }
      var before = String(location.href || '');
      var since = Date.now();
      try { if (typeof found.button.scrollIntoView === 'function') { found.button.scrollIntoView({ block: 'center' }); } } catch (e) { /* ignore */ }
      found.button.click();
      ui.clicked++;
      var detail = null;
      for (var waited = 0; waited < UI_WAIT_MS && !detail; waited += 500) {
        await sleep(500);
        detail = capturedDetailFor(r, since);
        if (!detail && challenged()) { break; }
      }
      if (detail) { filled.push(mergeDetail(r, detail)); ui.filled++; } else { ui.noResponse++; }
      closeReceipt();
      if (String(location.href || '') !== before && window.history && typeof window.history.back === 'function') { window.history.back(); }
      await sleep(UI_GAP_MS);
    }
    trail('ui-detail', ui.filled ? 'ok' : (ui.stopped || 'none'), ui.filled + ' of ' + todo.length);
    // Re-posted with lines; the app keeps the copy with the most lines per barcode.
    if (filled.length) { post({ type: 'receipts', receipts: filled }); }
    detailFailures = Math.max(0, detailFailures - filled.length);
  }

  /* ---------- Costco.com online orders (the site's own getOnlineOrders) ----------
   * Read from what the Orders page loaded, then by replaying the site's own captured request page by
   * page with only the dates and page number changed (its headers as captured; nothing forged). */
  var MAX_ORDER_PAGES = 20;
  function orderLike(o) {
    return !!(o && typeof o === 'object' && (o.orderNumber || o.sourceOrderNumber || o.orderHeaderId) && Array.isArray(o.orderLineItems));
  }
  function findOrders(json) {
    var out = [];
    (function visit(v, depth) {
      if (!v || typeof v !== 'object' || depth > 7) { return; }
      if (Array.isArray(v)) {
        if (v.some(orderLike)) { out = out.concat(v.filter(orderLike)); return; }
        v.forEach(function (x) { visit(x, depth + 1); });
        return;
      }
      Object.keys(v).forEach(function (k) { visit(v[k], depth + 1); });
    })(json && json.data !== undefined ? json.data : json, 0);
    return out;
  }
  function num(v) {
    if (v === null || v === undefined || v === '') { return undefined; }
    var n = Number(String(v).replace(/[$,]/g, ''));
    return isFinite(n) ? n : undefined;
  }
  function orderToReceipt(o) {
    var id = String(o.orderNumber || o.sourceOrderNumber || o.orderHeaderId);
    var placed = String(o.orderPlacedDate || o.orderedDate || o.orderDate || o.createdDate || '').trim();
    var lines = (o.orderLineItems || []).filter(function (l) { return l && !/cancel/i.test(String(l.status || l.orderStatus || '')); });
    return {
      transactionBarcode: 'online-' + id,
      transactionDate: placed,
      channel: 'online',
      warehouseName: 'Costco.com (Online)',
      warehouseNumber: '',
      total: num(o.orderTotal),
      itemArray: lines.map(function (l) {
        return {
          itemNumber: String(l.itemNumber || l.itemId || ''),
          itemDescription01: String(l.itemDescription || l.description || l.itemName || ''),
          unit: num(l.orderedTotalQuantity) || num(l.quantity) || 1,
          amount: num(l.merchandiseTotalAmount) !== undefined ? num(l.merchandiseTotalAmount) : (num(l.lineTotal) !== undefined ? num(l.lineTotal) : num(l.price))
        };
      })
    };
  }
  function capturedOrdersRequest() {
    var reqs = capRequests().filter(function (r) {
      return r.gql && /onlineorders/i.test(String(r.gql.operationName || '') + ' ' + String(r.gql.query || '').slice(0, 200)) && r.gql.variables;
    });
    return reqs.length ? reqs[reqs.length - 1] : null;
  }
  async function onlineOrders() {
    var orders = [];
    capResponses().forEach(function (resp) { orders = orders.concat(findOrders(resp.json)); });
    var passiveCount = orders.length;
    var pages = 0;
    var req = capturedOrdersRequest();
    if (req) {
      var base = clone(req.gql.variables) || {};
      var slots = dateSlots(base);
      if (slots) {
        // The site's own date format (YYYY-MM-DD for getOnlineOrders), from the start of this run to today.
        setPath(base, slots.start.path, fmtDate(historyStart(), 'YYYY-MM-DD', slots.start.info.suffix));
        setPath(base, slots.end.path, fmtDate(new Date(), 'YYYY-MM-DD', slots.end.info.suffix));
      }
      var size = Number(base.pageSize) || 0;
      for (var page = 1; page <= MAX_ORDER_PAGES; page++) {
        var vars = clone(base);
        if (Object.prototype.hasOwnProperty.call(vars, 'pageNumber')) { vars.pageNumber = page; } else if (page > 1) { break; }
        var got;
        try {
          got = findOrders(await sendCaptured(req, vars, 'orders-replay'));
        } catch (e) {
          log('Online orders page ' + page + ' failed: ' + String(e.message || e).slice(0, 120));
          break;
        }
        pages++;
        orders = orders.concat(got);
        if (!got.length || (size && got.length < size)) { break; }
        await sleep(800);
      }
    }
    var byId = {};
    orders.forEach(function (o) { byId[String(o.orderNumber || o.sourceOrderNumber || o.orderHeaderId)] = o; });
    var receipts = Object.keys(byId).map(function (k) { return orderToReceipt(byId[k]); });
    diag.online = { passive: passiveCount, replayPages: pages, orders: receipts.length, requestSeen: !!req };
    if (!receipts.length) { trail('online-orders', req ? 'none' : 'skip', req ? '0 orders' : 'no site request'); return; }
    var n = await ingest(receipts);
    trail('online-orders', 'ok', n + ' order(s)');
  }

  /* ---------- strategies ---------- */
  async function passive() {
    var resps = capResponses();
    var lists = [];
    var earliest = null;
    resps.forEach(function (resp) {
      var list = findReceipts(resp.json);
      if (!list || !list.some(receiptLike)) { return; }
      lists.push(list);
      var req = capRequests().filter(function (q) { return q.id === resp.requestId; })[0];
      var slots = req && req.gql ? dateSlots(req.gql.variables) : null;
      if (slots && (!earliest || slots.start.info.date.getTime() < earliest.getTime())) { earliest = slots.start.info.date; }
    });
    if (!lists.length) { throw errorWith('SKIP', resps.length ? resps.length + ' captured response(s) without receipts' : 'no captured site response'); }
    diag.siteReceiptsSeen = true;
    progress({ message: 'Reading the receipts Costco already loaded…' });
    var count = await queueOrIngest([].concat.apply([], lists));
    return { ok: true, count: count, coveredFrom: earliest };
  }

  async function replay(fromEnd) {
    var found = capturedListRequest();
    if (!found) { throw errorWith('SKIP', 'no captured list request with date variables'); }
    var req = found.req;
    var slots = found.slots;
    var f = slots.format;
    var now = new Date();
    var lookbackStart = historyStart();
    var end = dayStart(fromEnd || now);
    var chunk = slots.spanDays;
    var totalDays = Math.max(1, daysBetween(lookbackStart, end) + 1);
    if (Math.ceil(totalDays / chunk) > MAX_REPLAY_PAGES) { chunk = Math.ceil(totalDays / MAX_REPLAY_PAGES); }
    // US date padding: ambiguous dimensions (null) start padded and are flipped only when Costco rejects a page.
    var pads = f.kind === 'us'
      ? { mp: f.monthPad === null ? true : f.monthPad, dp: f.dayPad === null ? true : f.dayPad, mAmb: f.monthPad === null, dAmb: f.dayPad === null }
      : null;
    function usLabel() {
      return (pads.mp ? 'MM' : 'M') + '/' + (pads.dp ? 'DD' : 'D') + '/YYYY' + (pads.mAmb || pads.dAmb ? ' (padding inferred)' : '');
    }
    diag.replay = {
      operationName: redactKey(req.gql.operationName || '(anonymous)'),
      host: (function () { try { return new URL(req.url).hostname || ''; } catch (e) { return ''; } })(),
      variableNames: Object.keys(req.gql.variables || {}).map(redactKey),
      dateVariables: [slots.start.name, slots.end.name],
      dateFormat: pads ? usLabel() : f.label,
      siteChunkDays: slots.spanDays,
      chunkDays: chunk,
      headerNames: Object.keys(replayHeaders(req)),
      pages: 0
    };
    function build(start, end, p) {
      var v = clone(req.gql.variables) || {};
      [[slots.start, start], [slots.end, end]].forEach(function (pair) {
        var slot = pair[0];
        var d = pair[1];
        setPath(v, slot.path, pads
          ? fmtDate(d, (p.mp ? 'MM' : 'M') + '/' + (p.dp ? 'DD' : 'D') + '/YYYY')
          : fmtDate(d, 'YYYY-MM-DD', slot.info.suffix));
      });
      return v;
    }
    var count = 0;
    var empty = 0;
    var steps = Math.max(1, Math.ceil(totalDays / chunk));
    for (var page = 0; end.getTime() >= lookbackStart.getTime() && page < MAX_REPLAY_PAGES; page++) {
      var start = addDays(end, -(chunk - 1));
      if (start.getTime() < lookbackStart.getTime()) { start = lookbackStart; }
      checkStop();
      live.chunk = rangeLabel(start, end);
      progress({ message: 'Finding receipts\u2026 ' + live.chunk, step: page + 1, steps: steps });
      var vars = build(start, end, pads);
      var json = null;
      try {
        json = await sendCaptured(req, vars, 'replay');
      } catch (e) {
        // "11/24" tells nothing about "9/24" vs "09/24": when Costco rejects a page, try the other padding.
        var candidates = [];
        if (pads && pads.mAmb) { candidates.push({ mp: !pads.mp, dp: pads.dp }); }
        if (pads && pads.dAmb) { candidates.push({ mp: pads.mp, dp: !pads.dp }); }
        if (pads && pads.mAmb && pads.dAmb) { candidates.push({ mp: !pads.mp, dp: !pads.dp }); }
        for (var c = 0; c < candidates.length && !json; c++) {
          var alt = build(start, end, candidates[c]);
          if (JSON.stringify(alt) === JSON.stringify(vars)) { continue; }
          try {
            json = await sendCaptured(req, alt, 'replay');
            if (candidates[c].mp !== pads.mp) { pads.mAmb = false; }
            if (candidates[c].dp !== pads.dp) { pads.dAmb = false; }
            pads.mp = candidates[c].mp;
            pads.dp = candidates[c].dp;
            vars = alt;
            log('Replay switched to ' + usLabel() + ' dates after: ' + String(e.message || e).slice(0, 120));
          } catch (e2) { /* try the next candidate */ }
        }
        if (!json) {
          // Older dates rejected after earlier pages worked: the end of the history Costco keeps.
          if (FULL && page > 0) { history.complete = true; log('Older receipts not available: ' + String(e.message || e).slice(0, 120)); break; }
          throw e;
        }
      }
      // An accepted page with a 1-digit month or day confirms the padding.
      if (pads) {
        if (start.getMonth() < 9 || end.getMonth() < 9) { pads.mAmb = false; }
        if (start.getDate() < 10 || end.getDate() < 10) { pads.dAmb = false; }
        diag.replay.dateFormat = usLabel();
      }
      var list = findReceipts(json);
      if (list === null) { throw errorWith('SHAPE', 'the site query answered without a receipts list'); }
      var extras = await refundExtras(vars, async function (v) {
        return findReceipts(await sendCaptured(req, v, 'refund-variant')) || [];
      });
      count += await queueOrIngest(list.concat(extras));
      history.chunks++;
      diag.replay.pages = page + 1;
      empty = list.length ? 0 : empty + 1;
      if (FULL && empty >= EMPTY_CHUNKS_TO_STOP) { history.complete = true; break; }
      end = addDays(start, -1);
      await sleep(300);
    }
    if (FULL && end.getTime() < lookbackStart.getTime()) { history.complete = true; }
    return { ok: true, count: count };
  }

  async function tryStrategy(name, fn) {
    live.strategy = name;
    postLive(true);
    var before = total;
    try {
      var result = await fn();
      trail(name, 'ok', (total - before) + ' receipt(s)');
      return { ok: true, result: result || {} };
    } catch (e) {
      var msg = String((e && e.message) || e);
      if (e && e.code === 'SKIP') { trail(name, 'skip', msg.replace(/^SKIP: /, '')); } else { trail(name, 'fail', msg); }
      if (e && e.code !== 'SKIP') { log(name + ' failed: ' + msg.slice(0, 200)); }
      return { ok: false, error: e, posted: total - before };
    }
  }

  /* passive, then replay (also for the older months after passive), then our own query. */
  async function runStrategies(storage) {
    var p = await tryStrategy('passive', passive);
    var olderFrom = p.ok && p.result.coveredFrom ? addDays(p.result.coveredFrom, -1) : null;
    var lookbackStart = historyStart();
    if (p.ok && (!p.result.coveredFrom || olderFrom.getTime() < lookbackStart.getTime())) { return 'passive'; }
    var r = await tryStrategy('replay', function () { return replay(olderFrom); });
    if (r.ok) { return p.ok ? 'passive+replay' : 'replay'; }
    var sessions = [capturedSession(), storage].filter(Boolean);
    for (var i = 0; i < sessions.length; i++) {
      if (i > 0 && sessions[i].auth === sessions[i - 1].auth) { continue; }
      session = sessions[i];
      diag.tokenKey = session.tokenKey;
      var h = await tryStrategy('hardcoded', function () { return hardcodedAll(olderFrom); });
      if (h.ok) { return p.ok ? 'passive+hardcoded' : 'hardcoded'; }
      var status = h.error && h.error.status;
      if (status !== 401 && status !== 403) { break; } // another token will not fix a request shape problem
    }
    if (p.ok) {
      log('Only the receipts the Orders page showed could be imported; older ones failed.');
      return 'passive';
    }
    return null;
  }

  /* Second run: give the Orders page time to make its own receipts call. */
  async function waitForSite() {
    trail('wait-capture', 'start');
    var listSeenAt = -1;
    var clicks = 0;
    for (var waited = 0; waited <= WAIT_MS; waited += 1000) {
      var hasResponse = capResponses().some(function (r) { var l = findReceipts(r.json); return l && l.some(receiptLike); });
      if (hasResponse) { trail('wait-capture', 'site receipts seen', waited + ' ms'); return; }
      if (capturedListRequest()) {
        if (listSeenAt < 0) { listSeenAt = waited; }
        if (waited - listSeenAt >= 3000) { trail('wait-capture', 'site request seen', waited + ' ms'); return; }
      } else if ((waited === 3000 || waited === 10000) && clicks < 2) {
        if (clickWarehouseTab()) { clicks++; trail('warehouse-tab', 'clicked'); }
      }
      if (listSeenAt < 0 && waited >= 10000 && capturedSession()) { trail('wait-capture', 'site token seen', waited + ' ms'); return; }
      if (waited % 5000 === 0) { progress({ message: 'Waiting for Costco to load your orders…' }); }
      await sleep(1000);
    }
    trail('wait-capture', 'timeout', WAIT_MS + ' ms');
  }

  /* Every array of receipt-like objects in a response (not only "receipts"), with the key it sits under. */
  function arraysIn(json) {
    var out = [];
    (function visit(v, depth, key) {
      if (!v || typeof v !== 'object' || depth > 6) { return; }
      if (Array.isArray(v)) {
        if (v.some(receiptLike)) { out.push({ key: key, list: v }); return; }
        v.forEach(function (x) { visit(x, depth + 1, key); });
        return;
      }
      Object.keys(v).forEach(function (k) {
        if (k === 'itemArray' || k === 'tenderArray' || k === 'couponArray') { return; }
        visit(v[k], depth + 1, k);
      });
    })(json && json.data !== undefined ? json.data : json, 0, '');
    return out;
  }
  /* Other transaction lists the Orders page loaded (refunds or adjustments may live outside receiptsWithCounts). */
  async function extraLists() {
    var lists = [];
    diag.listsSeen = [];
    capResponses().forEach(function (resp) {
      arraysIn(resp.json).forEach(function (a) {
        if (diag.listsSeen.length < 12) {
          diag.listsSeen.push({ op: redactKey(resp.operationName || '(anonymous)'), key: redactKey(a.key || '(root)'), count: a.list.length });
        }
        lists.push(a.list);
      });
    });
    var before = total;
    for (var i = 0; i < lists.length; i++) { await ingest(lists[i]); }
    if (total > before) { trail('extra-lists', 'ok', (total - before) + ' receipt(s)'); }
  }

  function captureSummary() {
    var cap = capStore();
    if (!cap) { return { requests: 0, responses: 0 }; }
    var reqs = capRequests();
    var resps = capResponses();
    var ops = [];
    reqs.forEach(function (r) { var n = r.gql && (r.gql.operationName || '(anonymous)'); if (n && ops.indexOf(n) < 0) { ops.push(redactKey(n)); } });
    return {
      requests: reqs.length,
      responses: resps.length,
      receiptResponse: resps.some(function (r) { var l = findReceipts(r.json); return !!(l && l.some(receiptLike)); }),
      operations: ops,
      headerNames: Object.keys(cap.headers || {}),
      sites: reqs.slice(-8).map(function (r) {
        var host = '';
        var path = '';
        try { var u = new URL(r.url); host = u.hostname || ''; path = u.pathname || ''; } catch (e) { host = ''; }
        if (!path) { path = String(r.url || '').split('?')[0].replace(/^https?:\/\/[^/]+/, ''); }
        var slots = r.gql ? dateSlots(r.gql.variables) : null;
        return {
          op: r.gql ? redactKey(r.gql.operationName || '(anonymous)') : null,
          host: redactKey(host),
          path: scrub(redactKey(path)),
          method: r.method,
          via: r.via,
          status: r.status,
          variables: r.gql ? describeVars(r.gql.variables) : null,
          dateVariables: slots ? [slots.start.name, slots.end.name] : null,
          dateFormat: slots ? formatLabel(slots.format) : null,
          chunkDays: slots ? slots.spanDays : null,
          headerNames: Object.keys(r.headers || {})
        };
      })
    };
  }
  function sendDiag() {
    try { diag.capture = captureSummary(); } catch (e) { diag.capture = { error: String(e && e.name || e).slice(0, 40) }; }
    post({ type: 'diag', data: diag });
  }

  function finalError(storage) {
    diag.signedOutCues = signedOutCues();
    if (diag.signedOutCues.length) {
      return 'NOT_SIGNED_IN: No Costco session was found on this page. Please sign in first.';
    }
    if (mainStatuses.length && mainStatuses.every(function (s) { return s === 401 || s === 403; }) && (storage || capturedSession())) {
      return 'AUTH_EXPIRED: Costco did not accept the session (HTTP ' + mainStatuses[mainStatuses.length - 1] + '). Please sign in again.';
    }
    var last = diag.trail.filter(function (t) { return t.r === 'fail'; }).pop();
    return 'RECEIPTS_CHANGED: Costco changed how receipts load.' + (last ? ' Last error (' + last.s + '): ' + last.d : '');
  }

  (async function main() {
    try {
      postLive(true);
      progress({ message: 'Checking your Costco session…' });
      var storage = storageSession();
      storageCached = storage;
      trail('storage', storage ? 'found' : 'none', storage ? storage.tokenKey : '');
      if (storage) { diag.tokenKey = storage.tokenKey; }
      var hint = memberHint(storage);
      diag.memberHint = !!hint;
      if (hint) { post({ type: 'account', membershipNumber: hint }); }
      if (!storage && !capturedSession()) {
        diag.signedOutCues = signedOutCues();
        if (diag.signedOutCues.length) {
          throw new Error('NOT_SIGNED_IN: No Costco session was found on this page. Please sign in first.');
        }
      }
      if (ATTEMPT >= 2) { await waitForSite(); }
      var used = await runStrategies(storage);
      if (deferred.length) {
        var all = deferred;
        deferred = [];
        await ingest(all);
      }
      if (!used && ATTEMPT < 2 && total === 0) {
        diag.signedOutCues = signedOutCues();
        if (diag.signedOutCues.length) {
          throw new Error('NOT_SIGNED_IN: No Costco session was found on this page. Please sign in first.');
        }
        trail('navigate', 'requested');
        post({ type: 'navigate', url: ordersLink() || DEFAULT_ORDERS_URL });
        sendDiag();
        return;
      }
      if (!used && total === 0 && !storage && !capturedSession()) {
        session = { auth: null, clientId: safeGet('clientID'), source: 'cookie', tokenKey: 'none (cookies only)' };
        credentialsMode = 'include';
        var c = await tryStrategy('cookie', function () { return hardcodedAll(null); });
        if (c.ok) {
          used = 'cookie';
        } else {
          var st = c.error && c.error.status;
          throw new Error('NO_SESSION: The page looks signed in, but Costco rejected the request' + (st ? ' (HTTP ' + st + ').' : ' (' + scrub(c.error && c.error.message).slice(0, 160) + ').'));
        }
      }
      if (!used) { throw new Error(finalError(storage)); }
      var uiTodo = failedDetail.filter(uiEligible).length;
      if (uiTodo && ATTEMPT < 2 && !onOrdersPage()) {
        // Details were rejected: open Orders & Purchases so the site can load each receipt itself.
        trail('navigate', 'requested', 'receipt details');
        post({ type: 'navigate', url: ordersLink() || DEFAULT_ORDERS_URL });
        sendDiag();
        return;
      }
      await extraLists();
      try { await onlineOrders(); } catch (oe) { trail('online-orders', 'fail', String(oe && oe.message || oe).slice(0, 160)); }
      if (uiTodo) { await uiDetails(); }
      diag.history = { mode: MODE, oldest: history.oldest, complete: history.complete, chunks: history.chunks, known: knownSkipped, details: detailsFetched, detailFailures: detailFailures };
      if (FULL) { post({ type: 'history', oldest: history.oldest || '', complete: history.complete }); }
      live.state = 'finished';
      postLive(true);
      sendDiag();
      post({ type: 'done', count: total, mode: used, strategy: used, detailFailures: detailFailures });
    } catch (e) {
      if (e && e.code === 'STOPPED') {
        // Everything posted so far is saved; the next sync skips it and continues.
        if (deferred.length) { log('Stopped before reading ' + deferred.length + ' listed receipt(s).'); }
        sendDiag();
        post({ type: 'done', count: total, mode: 'stopped', strategy: 'stopped', detailFailures: detailFailures });
        return;
      }
      var message = scrub(String((e && e.message) || e));
      live.state = 'failed';
      log('Import failed: ' + message.slice(0, 140));
      postLive(true);
      sendDiag();
      post({ type: 'error', message: message, partialCount: total });
    } finally {
      window.__cpwImportRunning = false;
    }
  })();
})();
