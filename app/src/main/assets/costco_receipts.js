/*
 * Costco Price Watch receipt importer. Runs INSIDE the costco.com page the user signed in to,
 * using that page's own session (no credentials are read, stored or automated).
 *
 * It calls the same GraphQL endpoint the costco.com "Orders & Purchases" page uses:
 *   POST https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql
 *   headers: costco-x-authorization: Bearer <id token>, costco-x-wcs-clientId, client-identifier,
 *            costco.env, costco.service
 *
 * Session discovery is layered, because Costco has moved its session around over time:
 *   1. storage: scan every localStorage / sessionStorage key (and readable cookies) for JWTs, raw or
 *      nested in JSON (MSAL / Azure AD B2C cache entries with credentialType + secret); pick a
 *      non-expired Costco / B2C token, preferring id tokens like the original scripts.
 *   2. captured: headers the site itself sent, recorded by costco_capture.js (document-start script).
 *   3. navigate: if the page looks signed in but nothing was found, ask the app to open Orders &
 *      Purchases (link read from the page), then wait up to 20 s for the site's own API call.
 *   4. cookie: last resort, call the endpoint with credentials: 'include' and no bearer.
 * Signed-out is only reported when the page shows signed-out cues (sign-in form, LogonForm URL,
 * "Sign In / Register" in the header). Privacy-safe diagnostics (key names only, never values) are
 * posted with every result.
 *   query:   receiptsWithCounts(startDate, endDate, documentType: "all", documentSubType: "all")
 *            (falls back to the legacy receipts(startDate, endDate) query)
 *   detail:  receiptsWithCounts(barcode, documentType: "warehouse") when a list entry has no items
 *
 * Results are posted back to the app with PriceTrackBridge.postMessage(JSON).
 * Placeholders replaced by the app: __LOOKBACK_MONTHS__, __ATTEMPT__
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

  var LOOKBACK_MONTHS = __LOOKBACK_MONTHS__;
  var ATTEMPT = __ATTEMPT__;
  var DEFAULT_ORDERS_URL = 'https://www.costco.com/myaccount/#/app/4900eb1f-0c10-4bd9-99c3-c59e6c1ecebf/ordersandpurchases';
  var ENDPOINT = 'https://ecom-api.costco.com/ebusiness/order/v1/orders/graphql';
  var CLIENT_IDENTIFIER = '481b1aec-aa3b-454b-b81b-48187e28f205';
  var NON_MERCH = /gas|fuel|car\s*wash/i;

  // documentType, documentSubType, transactionType and a negative total identify refund (return) receipts.
  var RECEIPT_FIELDS = ['warehouseName', 'receiptType', 'documentType', 'documentSubType', 'transactionDateTime', 'transactionDate',
    'companyNumber', 'warehouseNumber', 'operatorNumber', 'warehouseShortName', 'registerNumber',
    'transactionNumber', 'transactionType', 'transactionBarcode', 'total', 'totalItemCount', 'subTotal',
    'taxes', 'instantSavings', 'membershipNumber'];
  var ITEM_FIELDS = ['itemNumber', 'itemDescription01', 'frenchItemDescription1', 'itemDescription02',
    'frenchItemDescription2', 'itemIdentifier', 'unit', 'amount', 'taxFlag'];

  function fieldSet() { return { receipt: RECEIPT_FIELDS.slice(), item: ITEM_FIELDS.slice() }; }
  var listFields = fieldSet();
  var legacyFields = fieldSet();
  var detailFields = fieldSet();
  var mode = 'counts';
  var credentialsMode = null;
  var useIso = false;

  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  function pad(n) { return (n < 10 ? '0' : '') + n; }
  function fmt(d) {
    return useIso
      ? d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
      : pad(d.getMonth() + 1) + '/' + pad(d.getDate()) + '/' + d.getFullYear();
  }
  /* ---------- diagnostics (names and metadata only, never token or cookie values) ---------- */
  var diag = {
    path: (function () { try { return location.pathname + (location.hash ? '#' + location.hash.split('?')[0].slice(1, 80) : ''); } catch (e) { return ''; } })(),
    attempt: ATTEMPT,
    captureInstalled: !!window.__cpwCaptureInstalled,
    capturedHeaders: [],
    storage: [],
    strategies: [],
    signedOutCues: [],
    http: [],
    graphqlErrors: []
  };
  function sendDiag() { post({ type: 'diag', data: diag }); }
  function redactKey(k) {
    return String(k)
      .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, '<id>')
      .replace(/[A-Za-z0-9_.@-]{24,}/g, '<id>')
      .slice(0, 120);
  }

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
      cands.push({ token: token, payload: payload, score: score, clientId: clientId || '' });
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
        var store = pair[1]();
        for (var i = 0; i < store.length; i++) {
          var key = store.key(i);
          var entry = { store: pair[0], key: redactKey(key), jwt: false };
          diag.storage.push(entry);
          walk(store.getItem(key), key, 0, { kind: '', clientId: '' }, entry);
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
    return { auth: 'Bearer ' + found.best.token, clientId: clientId, source: 'storage', payload: found.best.payload };
  }

  /* ---------- 2. headers captured from the site's own requests ---------- */
  function capturedSession() {
    var cap = window.__cpwCaptured;
    if (!cap || !cap.headers) { return null; }
    diag.capturedHeaders = Object.keys(cap.headers);
    var auth = cap.headers['costco-x-authorization'];
    if (!auth) { return null; }
    return {
      auth: auth,
      clientId: cap.headers['costco-x-wcs-clientid'] || safeGet('clientID'),
      identifier: cap.headers['client-identifier'],
      env: cap.headers['costco.env'],
      service: cap.headers['costco.service'],
      source: 'captured'
    };
  }

  /* ---------- membership card hint (used only to pick the owner of shared household receipts) ---------- */
  var CARD_RE = /^\d{10,14}$/;
  function memberHint() {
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
    if (session && session.payload) { var fromToken = fromObject(session.payload, 0); if (fromToken) { return fromToken; } }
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

  /* ---------- signed-out cues and the Orders link ---------- */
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
      for (var i = 0; i < links.length; i++) {
        var href = links[i].href || links[i].getAttribute('href') || '';
        if (/ordersandpurchases|orderstatuscmd/i.test(href)) { return href; }
      }
    } catch (e) { /* ignore */ }
    return null;
  }

  var session = null;
  async function resolveSession() {
    session = storageSession();
    if (session) { diag.strategies.push('storage'); return true; }
    session = capturedSession();
    if (session) { diag.strategies.push('captured'); return true; }
    diag.signedOutCues = signedOutCues();
    if (diag.signedOutCues.length) {
      throw new Error('NOT_SIGNED_IN: No Costco session was found on this page. Please sign in first.');
    }
    if (ATTEMPT < 2) {
      diag.strategies.push('navigate');
      post({ type: 'navigate', url: ordersLink() || DEFAULT_ORDERS_URL });
      return false;
    }
    diag.strategies.push('wait-capture');
    for (var waited = 0; waited <= 20000; waited += 1000) {
      session = capturedSession() || storageSession();
      if (session) { diag.strategies.push(session.source); return true; }
      if (waited % 5000 === 0) { post({ type: 'progress', message: 'Waiting for Costco to load your orders…' }); }
      await sleep(1000);
    }
    diag.strategies.push('cookie');
    session = { auth: null, clientId: safeGet('clientID'), source: 'cookie' };
    credentialsMode = 'include';
    return true;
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

  async function gql(query, variables) {
    var headers = {
      'Content-Type': 'application/json-patch+json',
      'Costco.Env': session.env || 'ecom',
      'Costco.Service': session.service || 'restOrders',
      'Costco-X-Wcs-Clientid': session.clientId || '',
      'Client-Identifier': session.identifier || CLIENT_IDENTIFIER
    };
    if (session.auth) { headers['Costco-X-Authorization'] = session.auth; }
    var init = { method: 'POST', headers: headers, body: JSON.stringify({ query: query, variables: variables }) };
    if (credentialsMode) { init.credentials = credentialsMode; }
    var resp;
    try {
      resp = await fetch(ENDPOINT, init);
    } catch (netErr) {
      /* Same request the Orders page makes; if CORS rejects the cookie-less form, retry once with cookies. */
      if (!credentialsMode) {
        credentialsMode = 'include';
        return gql(query, variables);
      }
      throw netErr;
    }
    if (diag.http.length < 40) { diag.http.push(resp.status); }
    if (resp.status === 401 || resp.status === 403) {
      if (session.source === 'storage') {
        var captured = capturedSession();
        if (captured && captured.auth !== session.auth) { session = captured; diag.strategies.push('captured-after-' + resp.status); return gql(query, variables); }
      }
      if (session.source === 'cookie') {
        throw new Error('NO_SESSION: The page looks signed in, but Costco rejected the request (HTTP ' + resp.status + ').');
      }
      throw new Error('AUTH_EXPIRED: Costco did not accept the session (HTTP ' + resp.status + '). Please sign in again.');
    }
    var text = await resp.text();
    var json;
    try { json = JSON.parse(text); } catch (e) {
      throw new Error('BAD_RESPONSE: HTTP ' + resp.status + ' returned non-JSON: ' + text.slice(0, 160));
    }
    if (!resp.ok && !(json && json.errors)) { throw new Error('HTTP_' + resp.status + ': ' + text.slice(0, 160)); }
    return json;
  }

  /* Runs a query; when Costco's schema no longer has a field, drop it and retry. */
  async function gqlAdaptive(build, variables, fields) {
    for (var attempt = 0; attempt < 15; attempt++) {
      var json = await gql(build(fields), variables);
      if (!json.errors || !json.errors.length) { return json; }
      var removed = false;
      json.errors.forEach(function (err) {
        var m = /Cannot query field ["']?(\w+)["']?/i.exec((err && err.message) || '');
        if (!m) { return; }
        var f = m[1];
        if (f === 'itemArray') { fields.item = []; removed = true; return; }
        var i = fields.receipt.indexOf(f);
        if (i >= 0) { fields.receipt.splice(i, 1); removed = true; }
        var j = fields.item.indexOf(f);
        if (j >= 0) { fields.item.splice(j, 1); removed = true; }
      });
      json.errors.forEach(function (x) { if (diag.graphqlErrors.length < 10) { diag.graphqlErrors.push(String((x && x.message) || '').slice(0, 200)); } });
      if (!removed) {
        var hasData = json.data && Object.keys(json.data).some(function (k) { return json.data[k]; });
        if (hasData) { return json; }
        throw new Error('GRAPHQL: ' + json.errors.map(function (x) { return x && x.message; }).join('; ').slice(0, 300));
      }
    }
    throw new Error('GRAPHQL: Too many schema mismatches; Costco may have changed its receipts API.');
  }

  async function fetchRange(start, end) {
    var vars = { startDate: fmt(start), endDate: fmt(end), documentType: 'all', documentSubType: 'all' };
    if (mode === 'counts') {
      try {
        var json = await gqlAdaptive(listQueryWithCounts, vars, listFields);
        var rwc = json.data && json.data.receiptsWithCounts;
        if (!rwc || !Array.isArray(rwc.receipts)) {
          if (rwc && rwc.receipts === null) { return []; }
          throw new Error('SHAPE: data.receiptsWithCounts.receipts is missing.');
        }
        return rwc.receipts;
      } catch (e) {
        var msg = String((e && e.message) || e);
        if (/NOT_SIGNED_IN|AUTH_EXPIRED|NO_SESSION/.test(msg)) { throw e; }
        if (!useIso && /date/i.test(msg)) {
          useIso = true;
          post({ type: 'log', message: 'Retrying with ISO dates: ' + msg.slice(0, 120) });
          return fetchRange(start, end);
        }
        post({ type: 'log', message: 'receiptsWithCounts failed (' + msg.slice(0, 160) + '); trying the legacy receipts query.' });
        mode = 'legacy';
      }
    }
    var legacy = await gqlAdaptive(listQueryLegacy, { startDate: vars.startDate, endDate: vars.endDate }, legacyFields);
    if (!legacy.data || !Array.isArray(legacy.data.receipts)) {
      throw new Error('SHAPE: Neither receiptsWithCounts nor receipts returned a list. Costco may have changed its site.');
    }
    return legacy.data.receipts;
  }

  async function fetchDetail(barcode) {
    var json = await gqlAdaptive(detailQuery, { barcode: barcode, documentType: 'warehouse' }, detailFields);
    var rwc = json.data && json.data.receiptsWithCounts;
    return (rwc && Array.isArray(rwc.receipts) && rwc.receipts[0]) || null;
  }

  function needsDetail(r) {
    if (NON_MERCH.test([r.receiptType, r.documentType].join(' '))) { return false; }
    return !Array.isArray(r.itemArray) || (r.itemArray.length === 0 && (r.totalItemCount || 0) > 0);
  }

  (async function main() {
    var total = 0;
    var seen = {};
    var detailFailures = 0;
    try {
      post({ type: 'progress', message: 'Checking your Costco session…' });
      if (!(await resolveSession())) { sendDiag(); return; }
      var hint = memberHint();
      diag.memberHint = !!hint;
      if (hint) { post({ type: 'account', membershipNumber: hint }); }
      var now = new Date();
      for (var i = 0; i < LOOKBACK_MONTHS; i++) {
        var end = new Date(now.getFullYear(), now.getMonth() - i, now.getDate());
        var start = new Date(now.getFullYear(), now.getMonth() - i - 1, now.getDate() + 1);
        post({ type: 'progress', message: 'Fetching receipts ' + fmt(start) + ' to ' + fmt(end) + '…', step: i + 1, steps: LOOKBACK_MONTHS });
        var list = await fetchRange(start, end);
        var batch = [];
        for (var k = 0; k < list.length; k++) {
          var r = list[k];
          if (!r) { continue; }
          var key = r.transactionBarcode || [r.transactionDateTime, r.transactionDate, r.warehouseNumber, r.total].join('|');
          if (seen[key]) { continue; }
          seen[key] = true;
          if (needsDetail(r) && r.transactionBarcode) {
            try {
              var detail = await fetchDetail(r.transactionBarcode);
              if (detail) { r = Object.assign({}, r, detail); }
              await sleep(250);
            } catch (de) {
              detailFailures++;
              post({ type: 'log', message: 'Detail failed for ' + r.transactionBarcode + ': ' + String(de.message || de).slice(0, 120) });
            }
          }
          batch.push(r);
        }
        total += batch.length;
        if (batch.length) { post({ type: 'receipts', receipts: batch }); }
        await sleep(300);
      }
      sendDiag();
      post({ type: 'done', count: total, mode: mode, dateFormat: useIso ? 'iso' : 'us', detailFailures: detailFailures });
    } catch (e) {
      var message = String((e && e.message) || e);
      if (session && session.source === 'cookie' && !/^(NO_SESSION|NOT_SIGNED_IN)/.test(message)) {
        message = 'NO_SESSION: The page looks signed in, but the session could not be used (' + message.slice(0, 160) + ')';
      }
      sendDiag();
      post({ type: 'error', message: message, partialCount: total });
    } finally {
      window.__cpwImportRunning = false;
    }
  })();
})();
