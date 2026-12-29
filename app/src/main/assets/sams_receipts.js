/*
 * Price Track: Sam's Club purchase history importer. Runs INSIDE the samsclub.com page the user
 * signed in to, with that page's own sign-in (no credentials are read, stored or automated).
 *
 * sams_capture.js (document-start) keeps the site's own purchase-history requests and JSON
 * responses inside the page. Strategies, in order:
 *   1. passive: orders in the responses the Purchase History page already loaded.
 *   2. replay:  the site's own captured list request, sent again with only its paging (page,
 *               offset, cursor), date or year variables changed, in the same format, until empty.
 *   3. dom:     the rendered list (with "Load more"), each trip opened in the site's own UI so the
 *               site loads its detail, then read from the captured response or the rendered page.
 * Missing details: the site's captured detail request with only the order id changed, else the
 * site's UI. Batches of up to 10 are posted as soon as they are listed; details follow.
 *
 * Human checks: on /are-you-human, a press-and-hold, a captcha or a bot-check response, it stops at
 * once and reports NEEDS_YOU; it never touches the check and never forges or reuses bot-check
 * tokens (captured bot-check headers are dropped and never replayed).
 *
 * Posts PriceTrackBridge.postMessage(JSON): progress, receipts, log, live, diag, navigate, history,
 * done, error. Diagnostics carry names, paths, key shapes and counts only, never values.
 * Placeholders replaced by the app: __ATTEMPT__, __MODE__, __SINCE__, __KNOWN__
 */
(function () {
  'use strict';
  var BRIDGE = window.PriceTrackBridge;
  function post(msg) {
    try { BRIDGE.postMessage(JSON.stringify(msg)); } catch (e) { /* bridge unavailable */ }
  }
  if (!BRIDGE) { return; }
  // First line: the app knows the script started, on which page, and how signed in it looks.
  (function () {
    var first = { attempt: Number('__ATTEMPT__') || 0, state: 'starting', path: '', signedIn: null, startedAt: Date.now(), elapsedMs: 0, lastLog: [] };
    try { first.path = String(location.pathname || '').replace(/\d{4,}/g, '<n>').slice(0, 80); } catch (e) { first.path = '(unreadable)'; }
    try { first.signedIn = /sign out|log out|\b[Hh]i,?\s+[A-Z][a-z]+/.test(String((document.body && document.body.innerText) || '').slice(0, 5000)); } catch (e) { /* unknown */ }
    post({ type: 'live', data: first });
  })();
  // Injected again on the same page (a route change): the run in progress carries on.
  if (window.__ptSamsImportRunning) { post({ type: 'log', message: 'Importer already running on this page.' }); return; }
  try {
  window.__ptSamsImportRunning = true;
  window.__ptSamsStop = false;

  var ATTEMPT = __ATTEMPT__;
  var MODE = '__MODE__';
  var FULL = MODE === 'full';
  var SINCE = '__SINCE__';
  var KNOWN = __KNOWN__;
  var knownSet = {};
  (KNOWN || []).forEach(function (b) { knownSet[String(b)] = true; });
  var ORIGIN = 'https://www.samsclub.com';
  /* Unconfirmed guesses, used only when the account menu has no Purchase History link. */
  var CANDIDATES = [ORIGIN + '/orders', ORIGIN + '/account/purchase-history'];
  var MAX_ATTEMPT = 12;
  // Kept by the app across page loads: trips still without prices and the order page being tried.
  var STATE = __STATE__;
  if (!STATE || typeof STATE !== 'object') { STATE = {}; }
  /* Order detail pages to try, in order, with the id kind each one uses. */
  var DETAIL_PATTERNS = [['/en/orders/', 'id'], ['/en/orders/', 'displayId'], ['/orders/', 'id']];
  var POST_EVERY = 10;
  var MAX_PAGES = 60;
  var MAX_YEARS = 6;
  var EMPTY_TO_STOP = 2;
  var REQUEST_TIMEOUT_MS = 30000;
  var WAIT_SITE_MS = 15000;
  var TAB_WAIT_MS = 8000;
  var UI_WAIT_MS = 10000;
  var UI_GAP_MS = 2000;
  var UI_MAX = 40;
  var LOAD_MORE_MAX = 30;
  var FORBIDDEN_HEADER = /^(content-length|host|cookie|cookie2|origin|referer|user-agent|accept-encoding|connection|keep-alive|te|trailer|transfer-encoding|upgrade|via|sec-|proxy-|x-px|_px|x-acf|x-akamai|akamai|x-kpsdk|x-dtpc|x-recaptcha|x-captcha|x-hmac|x-signature)/i;
  var CHALLENGE = /are you (a )?human|press\s*(&|and)\s*hold|verify (that )?you are (a )?human|robot or human|you have been blocked|access to this page has been blocked|you are now in line/i;
  var CHALLENGE_JSON = /"blockScript"|"appId"\s*:\s*"PX|"captchaUrl"|hcaptcha\.com|recaptcha\/api/i;
  var rawFetch = typeof window.__ptSamsRawFetch === 'function' ? window.__ptSamsRawFetch : window.fetch;

  /* ---------- small helpers ---------- */
  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  function withTimeout(p, ms, label) {
    return new Promise(function (resolve, reject) {
      var done = false;
      setTimeout(function () { if (!done) { done = true; reject(new Error('TIMEOUT: ' + label)); } }, ms);
      Promise.resolve(p).then(function (v) { if (!done) { done = true; resolve(v); } }, function (e) { if (!done) { done = true; reject(e); } });
    });
  }
  function pad(n) { return (n < 10 ? '0' : '') + n; }
  function iso(d) { return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); }
  function addDays(d, n) { return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n); }
  function daysBetween(a, b) { return Math.round((new Date(b.getFullYear(), b.getMonth(), b.getDate()) - new Date(a.getFullYear(), a.getMonth(), a.getDate())) / 86400000); }
  function clone(v) { return v === undefined ? undefined : JSON.parse(JSON.stringify(v)); }
  function checkStop() {
    if (window.__ptSamsStop) { var e = new Error('STOPPED: Stopped by the user.'); e.code = 'STOPPED'; throw e; }
  }
  function err(code, message) { var e = new Error(code + ': ' + message); e.code = code; return e; }

  /* ---------- privacy ---------- */
  function scrub(s) {
    return String(s === undefined || s === null ? '' : s)
      .replace(/Bearer\s+\S+/gi, 'Bearer <token>')
      .replace(/[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}/g, '<jwt>')
      .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, '<email>')
      .replace(/[A-Za-z]*\d[A-Za-z0-9-]{5,}/g, '<id>');
  }
  function redactKey(k) {
    return String(k)
      .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, '<id>')
      .replace(/\d{4,}/g, '<n>')
      .replace(/[A-Za-z0-9_.@-]{32,}/g, '<id>')
      .slice(0, 60);
  }
  function scrubPath(p) { return String(p || '').split('/').map(function (seg) { return /\d{4,}|[A-Za-z0-9_-]{24,}/.test(seg) ? '<id>' : seg; }).join('/').slice(0, 120); }
  /* Keys only (never values): {key: shape}, arrays as [shape of the first, count]. */
  function keyShape(v, depth) {
    if (v === null || v === undefined) { return null; }
    if (Array.isArray(v)) { return v.length ? ['n=' + v.length, depth < 12 ? keyShape(v[0], depth + 1) : '…'] : []; }
    if (typeof v === 'object') {
      if (depth >= 12) { return '{…}'; }
      var out = {};
      Object.keys(v).slice(0, 40).forEach(function (k) { out[redactKey(k)] = keyShape(v[k], depth + 1); });
      return out;
    }
    return typeof v === 'number' ? 'n' : typeof v === 'boolean' ? 'b' : 's';
  }

  /* ---------- live snapshot and diagnostics ---------- */
  var live = { runId: String(Date.now()) + '-' + Math.floor(Math.random() * 1e6), attempt: ATTEMPT, mode: MODE, state: 'running', strategy: '',
    listed: 0, posted: 0, details: 0, detailFailures: 0, startedAt: Date.now(), lastProgressAt: Date.now(), lastLog: [] };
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
  function progress(message, step, steps) {
    live.lastProgressAt = Date.now();
    post({ type: 'progress', message: message, step: step || 0, steps: steps || 0 });
    postLive(false);
  }
  function log(message) {
    var m = scrub(message).slice(0, 300);
    live.lastLog.push({ t: new Date().toISOString().slice(11, 19), m: m.slice(0, 160) });
    if (live.lastLog.length > 5) { live.lastLog.shift(); }
    post({ type: 'log', message: m });
    postLive(false);
  }
  var diag = { importer: 'sams-1', attempt: ATTEMPT, mode: MODE, path: scrubPath(location.pathname), captureInstalled: !!window.__ptSamsCaptureInstalled,
    strategies: [], trail: [], http: [], errors: [], challenge: false, signedOutCues: [], paging: null, dom: {}, counts: {} };
  function trail(strategy, result, detail) {
    if (diag.strategies[diag.strategies.length - 1] !== strategy) { diag.strategies.push(strategy); }
    var entry = { s: strategy, r: result };
    if (detail) { entry.d = scrub(detail).slice(0, 300); }
    if (diag.trail.length < 80) { diag.trail.push(entry); }
  }
  function noteError(where, e) {
    if (diag.errors.length < 12) { diag.errors.push({ at: where, m: scrub(String((e && e.message) || e)).slice(0, 300) }); }
  }

  /* ---------- page state ---------- */
  function bodyText() { try { return String((document.body && document.body.innerText) || ''); } catch (e) { return ''; } }
  /* On screen with a real size (hidden or zero-size bot-check containers are on every page). */
  function onScreen(el) {
    try {
      var r = el.getBoundingClientRect && el.getBoundingClientRect();
      if (!r || r.width < 20 || r.height < 20 || r.bottom <= 0 || r.right <= 0) { return false; }
      if (r.top >= (window.innerHeight || 10000) || r.left >= (window.innerWidth || 10000)) { return false; }
      var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
      return !st || (st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0');
    } catch (e) { return false; }
  }
  function siteAnswered() { var c = window.__ptSamsCaptured; return !!(c && c.okAt); }
  /* A human check only for: its own path, a visible check element, or a page that is nothing but the check. */
  function challenged() {
    try {
      if (/^\/(are-you-human|blocked)(\/|$)/i.test(String(location.pathname || ''))) { return true; }
      if (siteAnswered()) { return false; }
      var boxes = all('#px-captcha, iframe').filter(function (el) {
        return el.id === 'px-captcha' || /captcha|perimeterx|hcaptcha|challenge|\/px\//i.test(attr(el, 'src'));
      });
      if (boxes.some(onScreen)) { return true; }
      var text = (String(document.title || '') + ' ' + bodyText()).slice(0, 4000);
      return CHALLENGE.test(text) && bodyText().length < 1500 && all('a[href]').length < 15;
    } catch (e) { return false; }
  }
  function controlTexts() { return all('a, button').map(function (el) { return textOf(el); }); }
  function signedInCues() {
    var cues = [];
    try {
      var t = bodyText().slice(0, 20000);
      var controls = controlTexts();
      if (/\bsign out\b|\blog out\b/i.test(t)) { cues.push('sign-out'); }
      if (/\b[Hh]i,?\s+[A-Z][a-z]+/.test(t)) { cues.push('first-name'); }
      if (controls.some(function (x) { return /^purchase history$/i.test(x); }) && controls.some(function (x) { return /^membership/i.test(x); })) { cues.push('account-menu'); }
    } catch (e) { /* ignore */ }
    return cues;
  }
  function signedOutCues() {
    var cues = [];
    try {
      if (/\/(login|signin|sign-in)\b/i.test(String(location.pathname || ''))) { cues.push('path'); }
      if (document.querySelector && document.querySelector('input[type="password"]')) { cues.push('password-field'); }
      if (signedInCues().length) { return cues; }
      if (controlTexts().some(function (x) { return /^sign in$/i.test(x); })) { cues.push('sign-in-link'); }
      if (/please sign in|sign in to (continue|view|see)/i.test(bodyText().slice(0, 20000))) { cues.push('sign-in-text'); }
    } catch (e) { /* ignore */ }
    return cues;
  }
  function needsYou(where) {
    diag.challenge = true;
    trail('challenge', 'seen', where);
    return err('NEEDS_YOU', "Complete the site's check to continue.");
  }
  function guard(where) {
    checkStop();
    if (challenged()) { throw needsYou(where); }
  }
  function textOf(el) { return String((el && (el.innerText || el.textContent)) || '').replace(/\s+/g, ' ').trim(); }
  function attr(el, name) { try { return String((el.getAttribute && el.getAttribute(name)) || ''); } catch (e) { return ''; } }
  function visible(el) {
    try { if (el.getClientRects && el.getClientRects().length === 0) { return false; } } catch (e) { /* assume visible */ }
    return true;
  }
  function all(sel) { try { return Array.prototype.slice.call(document.querySelectorAll(sel) || []); } catch (e) { return []; } }
  function clickables() { return all('button, a, [role="button"], [role="tab"]').filter(function (el) { return typeof el.click === 'function' && visible(el); }); }

  /* ---------- Purchase History link (read from the account menu, never hardcoded) ---------- */
  var HISTORY_TEXT = /purchase\s*history|order\s*history|^orders$|my orders|your orders|^purchases$/i;
  var HISTORY_HREF = /purchase-?history|order-?history|\/orders?\b|\/purchases?\b/i;
  function sameSite(href) { return typeof href === 'string' && href.indexOf(ORIGIN + '/') === 0; }
  function historyLink() {
    var best = null;
    var bestScore = 0;
    all('a[href]').forEach(function (a) {
      var href = String(a.href || '');
      if (!sameSite(href)) { return; }
      var t = textOf(a) || attr(a, 'aria-label');
      var score = (HISTORY_TEXT.test(t) ? 2 : 0) + (/purchase\s*history/i.test(t) ? 1 : 0) + (HISTORY_HREF.test(href) ? 1 : 0);
      if (score > bestScore) { bestScore = score; best = href; }
    });
    return bestScore >= 2 ? best : null;
  }
  function onHistoryPage() {
    var href = String(location.href || '');
    if (HISTORY_HREF.test(href.split('?')[0])) { return true; }
    return all('h1, h2').some(function (h) { return /purchase\s*history|order\s*history/i.test(textOf(h)); });
  }
  async function openAccountMenu() {
    var btn = clickables().filter(function (el) { return /^(account|my account)$/i.test(textOf(el)) || /^(account|my account)/i.test(attr(el, 'aria-label')); })[0];
    if (!btn) { return false; }
    btn.click();
    await sleep(1500);
    return true;
  }

  /* ---------- orders inside any JSON ---------- */
  var ID_KEYS = ['orderId', 'orderNumber', 'orderNo', 'tripId', 'transactionId', 'receiptId', 'receiptNumber', 'tcNumber', 'tcNbr', 'salesOrderId', 'purchaseId', 'visitId', 'displayId', 'id'];
  var DATE_KEYS = ['orderDate', 'purchaseDate', 'transactionDate', 'tripDate', 'orderPlacedDate', 'placedDate', 'purchasedOn', 'transactionDateTime', 'orderedDate', 'visitDate', 'createdDate', 'createdAt', 'date'];
  var LINE_KEYS = ['items', 'lineItems', 'orderLines', 'orderItems', 'lines', 'itemList', 'tripItems', 'receiptItems', 'purchasedItems', 'orderLineItems', 'itemDetails', 'products'];
  var GROUP_KEYS = ['groups', 'fulfillmentGroups', 'shipments', 'packages', 'orderGroups'];
  var NESTED_KEYS = ['details', 'orderDetails', 'detail', 'receipt', 'tripDetails', 'order', 'orderDetail'];
  var TOTAL_KEYS = ['total', 'orderTotal', 'totalAmount', 'grandTotal', 'transactionTotal', 'totalPrice', 'amountPaid', 'paidAmount', 'amount', 'priceDetails'];
  var PRICE_KEYS = /price|amount|total|cost/i;
  function str(o, keys) {
    for (var i = 0; i < keys.length; i++) {
      var v = o && o[keys[i]];
      if ((typeof v === 'string' && v.trim()) || typeof v === 'number') { return String(v).trim(); }
    }
    return '';
  }
  function dateIso(v) {
    if (typeof v === 'number' && v > 1e9) { return iso(new Date(v > 1e11 ? v : v * 1000)); }
    if (typeof v !== 'string' || v.length > 40) { return ''; }
    var m = /^(\d{4})-(\d{2})-(\d{2})/.exec(v);
    if (m) { return m[1] + '-' + m[2] + '-' + m[3]; }
    m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})/.exec(v);
    if (m) { return m[3] + '-' + pad(+m[1]) + '-' + pad(+m[2]); }
    var t = Date.parse(v);
    return isNaN(t) ? '' : iso(new Date(t));
  }
  function dateOf(o) {
    for (var i = 0; i < DATE_KEYS.length; i++) { var d = dateIso(o[DATE_KEYS[i]]); if (d) { return d; } }
    return '';
  }
  function itemLike(x) { return !!(x && typeof x === 'object' && !Array.isArray(x)); }
  function linesOf(o) {
    var i;
    for (i = 0; i < LINE_KEYS.length; i++) {
      var a = o[LINE_KEYS[i]];
      if (Array.isArray(a) && a.some(itemLike)) { return a; }
    }
    var grouped = [];
    GROUP_KEYS.forEach(function (g) {
      (Array.isArray(o[g]) ? o[g] : []).forEach(function (grp) {
        if (!grp || typeof grp !== 'object') { return; }
        LINE_KEYS.forEach(function (k) { if (Array.isArray(grp[k])) { grouped = grouped.concat(grp[k].filter(itemLike)); } });
      });
    });
    if (grouped.length) { return grouped; }
    for (i = 0; i < NESTED_KEYS.length; i++) {
      var c = o[NESTED_KEYS[i]];
      if (c && typeof c === 'object' && !Array.isArray(c)) {
        for (var j = 0; j < LINE_KEYS.length; j++) { if (Array.isArray(c[LINE_KEYS[j]]) && c[LINE_KEYS[j]].some(itemLike)) { return c[LINE_KEYS[j]]; } }
      }
    }
    return [];
  }
  function idOf(o) { return (o && o._pt && o._pt.id) || str(o, ID_KEYS); }
  /* Every identifier an order carries ({key: value}), so a detail request can be matched whichever one it uses. */
  function idsOf(o) {
    var out = {};
    if (!o || typeof o !== 'object') { return out; }
    ID_KEYS.forEach(function (k) { var v = str(o, [k]); if (v && v.length >= 4) { out[k] = v; } });
    GROUP_KEYS.forEach(function (g) {
      (Array.isArray(o[g]) ? o[g] : []).slice(0, 3).forEach(function (grp, i) {
        ['orderId', 'purchaseOrderId', 'displayId', 'groupId'].forEach(function (k) { var v = str(grp, [k]); if (v && v.length >= 4) { out[g + i + '.' + k] = v; } });
      });
    });
    return out;
  }
  function orderLike(o) {
    if (!o || typeof o !== 'object' || Array.isArray(o)) { return false; }
    var hasDate = !!dateOf(o);
    var hasId = ID_KEYS.some(function (k) { return k !== 'id' && str(o, [k]); });
    var hasTotal = TOTAL_KEYS.some(function (k) { return o[k] !== undefined && o[k] !== null; });
    return (linesOf(o).length > 0 && (hasDate || hasId || hasTotal)) || (hasDate && (hasId || hasTotal));
  }
  function findOrders(json) {
    var out = [];
    (function visit(v, depth) {
      if (!v || typeof v !== 'object' || depth > 12) { return; }
      if (Array.isArray(v)) { v.forEach(function (x) { visit(x, depth + 1); }); return; }
      if (orderLike(v)) { out.push(v); return; }
      Object.keys(v).forEach(function (k) { visit(v[k], depth + 1); });
    })(json, 0);
    return out;
  }
  /* A line with a price: details are not needed again. */
  function priced(line) {
    return Object.keys(line || {}).some(function (k) {
      var v = line[k];
      return PRICE_KEYS.test(k) && (typeof v === 'number' || (typeof v === 'string' && /\d/.test(v)) || (v && typeof v === 'object' && !Array.isArray(v)));
    });
  }
  function needsDetail(o) { var l = linesOf(o); return !l.length || !l.some(priced); }
  function nextToken(json) {
    var found = '';
    (function visit(v, depth) {
      if (found || !v || typeof v !== 'object' || depth > 4) { return; }
      Object.keys(v).forEach(function (k) {
        if (found) { return; }
        if (/^(nextPageCursor|nextCursor|nextPageToken|continuationToken|endCursor|nextToken|cursor)$/i.test(k) && typeof v[k] === 'string' && v[k]) { found = v[k]; return; }
        if (v[k] && typeof v[k] === 'object' && !Array.isArray(v[k])) { visit(v[k], depth + 1); }
      });
    })(json, 0);
    return found;
  }

  /* ---------- captured site traffic ---------- */
  function cap() { var c = window.__ptSamsCaptured; return c && typeof c === 'object' ? c : { requests: [], responses: [], products: [] }; }
  function capRequests() { return (cap().requests || []).slice(); }
  function capResponses() { return (cap().responses || []).slice(); }
  function capPriced() { return (cap().priced || []).slice(); }
  function requestOf(resp) { return capRequests().filter(function (q) { return q.id === resp.requestId; })[0] || null; }
  /* Which tab (In-Club / Online) loaded a response: tagged on the in-page capture entry after a tab click. */
  function channelOf(resp) { return (resp && resp._ptChannel) || ''; }

  /* ---------- the order store: listed orders, posted at once, details later ---------- */
  var orders = {};
  var orderList = [];
  var anon = 0;
  var total = 0;
  var detailFailures = 0;
  var knownSkipped = 0;
  var pendingPost = [];
  var history = { oldest: null, complete: false };
  /* Channel of an order learned from the site's own type filters (In Club, Online, Fuel, Scan & Go). */
  var labels = {};
  function wrap(o, channel, src) {
    var w = {};
    Object.keys(o).forEach(function (k) { w[k] = o[k]; });
    var prev = o._pt || {};
    var ids = idsOf(o);
    Object.keys(prev.ids || {}).forEach(function (k) { if (!ids[k]) { ids[k] = prev.ids[k]; } });
    var id = idOf(o) || prev.id || '';
    w._pt = { id: id, date: dateOf(o) || prev.date || '', channel: prev.channel || labels[id] || channel || '', src: prev.src || src, ids: ids };
    return w;
  }
  function flush(force) {
    while (pendingPost.length >= POST_EVERY || (force && pendingPost.length)) {
      var batch = pendingPost.splice(0, POST_EVERY);
      post({ type: 'receipts', receipts: batch });
      total += batch.length;
      live.posted += batch.length;
    }
    postLive(false);
  }
  /* Adds listed orders; returns how many were new. Known orders (saved with prices) are skipped. */
  function addOrders(list, channel, src) {
    var added = 0;
    list.forEach(function (o) {
      var w = wrap(o, channel, src);
      var id = w._pt.id || ('#' + (anon++));
      if (knownSet[id]) { if (!orders[id]) { orders[id] = { known: true }; knownSkipped++; } return; }
      var have = orders[id];
      if (have && have.known) { return; }
      if (!have) {
        orders[id] = { id: id, order: w, detailed: !needsDetail(w) };
        orderList.push(orders[id]);
        added++;
        live.listed++;
        if (w._pt.date && (!history.oldest || w._pt.date < history.oldest)) { history.oldest = w._pt.date; }
        pendingPost.push(w);
      } else if (needsDetail(have.order) && !needsDetail(w)) {
        have.order = merge(have.order, w);
        have.detailed = true;
        pendingPost.push(have.order);
      }
    });
    flush(false);
    return added;
  }
  function merge(a, b) {
    var m = {};
    Object.keys(a).forEach(function (k) { m[k] = a[k]; });
    Object.keys(b).forEach(function (k) { if (k !== '_pt' && b[k] !== undefined && b[k] !== null) { m[k] = b[k]; } });
    var ids = {};
    [a._pt.ids, b._pt && b._pt.ids].forEach(function (x) { Object.keys(x || {}).forEach(function (k) { if (!ids[k]) { ids[k] = x[k]; } }); });
    m._pt = { id: a._pt.id || (b._pt && b._pt.id), date: a._pt.date || (b._pt && b._pt.date), channel: a._pt.channel || (b._pt && b._pt.channel) || '', src: a._pt.src, ids: ids };
    return m;
  }

  /* ---------- requests (the site's own, replayed) ---------- */
  var http = diag.http;
  async function send(req) {
    var headers = {};
    Object.keys(req.headers || {}).forEach(function (k) { if (!FORBIDDEN_HEADER.test(k)) { headers[k] = req.headers[k]; } });
    var init = { method: req.method || 'GET', headers: headers, credentials: 'include' };
    if (req.body && init.method !== 'GET' && init.method !== 'HEAD') { init.body = req.body; }
    var resp = await withTimeout(rawFetch(req.url, init), REQUEST_TIMEOUT_MS, 'request');
    if (http.length < 40) { http.push(resp.status); }
    var text = await withTimeout(resp.text(), REQUEST_TIMEOUT_MS, 'response');
    if (!resp.ok && (CHALLENGE_JSON.test(String(text).slice(0, 3000)) || (resp.status === 403 && CHALLENGE.test(String(text).slice(0, 3000))))) { throw needsYou('response ' + resp.status); }
    if (resp.status === 401 || resp.status === 403) { throw err('AUTH', 'HTTP ' + resp.status); }
    if (!resp.ok) { throw err('HTTP', 'HTTP ' + resp.status + ' ' + scrub(String(text).slice(0, 200))); }
    try { return JSON.parse(text); } catch (e) { throw err('SHAPE', 'not JSON'); }
  }
  function queryPairs(url) {
    var q = String(url).split('#')[0].split('?')[1] || '';
    return q ? q.split('&').map(function (p) { var i = p.indexOf('='); return i < 0 ? [p, ''] : [p.slice(0, i), p.slice(i + 1)]; }) : [];
  }
  function decode(s) { try { return decodeURIComponent(String(s).replace(/\+/g, ' ')); } catch (e) { return String(s); } }
  function parseJson(v) { try { var j = JSON.parse(v); return j && typeof j === 'object' && !Array.isArray(j) ? j : null; } catch (e) { return null; } }
  /* Every scalar (or null) variable of a request: query parameters, JSON inside a query parameter
   * (GraphQL GET "variables"), and JSON body values, a few levels deep. */
  function slotsOf(req) {
    var slots = [];
    function visit(o, path, depth, where, param) {
      if (!o || typeof o !== 'object' || depth > 4) { return; }
      Object.keys(o).forEach(function (k) {
        var v = o[k];
        if (v && typeof v === 'object' && !Array.isArray(v)) { visit(v, path.concat([k]), depth + 1, where, param); } else if (v === null || typeof v === 'string' || typeof v === 'number') { slots.push({ where: where, param: param, key: k, path: path.concat([k]), value: v }); }
      });
    }
    queryPairs(req.url).forEach(function (p) {
      var name = decode(p[0]);
      var value = decode(p[1]);
      var j = parseJson(value);
      if (j) { visit(j, [], 0, 'qjson', name); } else { slots.push({ where: 'query', key: name, path: [name], value: value }); }
    });
    visit(req.json, [], 0, 'body', null);
    return slots;
  }
  function setIn(j, path, value, numeric) {
    var o = j;
    for (var i = 0; i < path.length - 1; i++) { if (!o[path[i]] || typeof o[path[i]] !== 'object') { o[path[i]] = {}; } o = o[path[i]]; }
    o[path[path.length - 1]] = numeric ? Number(value) : value === null ? null : String(value);
  }
  function withValue(req, slot, value) {
    var out = { url: req.url, method: req.method, headers: req.headers, body: req.body, json: req.json };
    var numeric = typeof slot.value === 'number';
    if (slot.where === 'query' || slot.where === 'qjson') {
      var base = String(req.url).split('?')[0];
      var hash = String(req.url).indexOf('#') >= 0 ? '#' + String(req.url).split('#')[1] : '';
      var q = queryPairs(req.url).map(function (p) {
        var name = decode(p[0]);
        if (slot.where === 'query' && name === slot.key) { return p[0] + '=' + encodeURIComponent(String(value)); }
        if (slot.where === 'qjson' && name === slot.param) {
          var j = parseJson(decode(p[1])) || {};
          setIn(j, slot.path, value, numeric);
          return p[0] + '=' + encodeURIComponent(JSON.stringify(j));
        }
        return p.join('=');
      });
      out.url = base + '?' + q.join('&') + hash;
    } else {
      var jb = clone(req.json) || {};
      setIn(jb, slot.path, value, numeric);
      out.json = jb;
      out.body = JSON.stringify(jb);
    }
    return out;
  }
  function dateSlot(s) {
    if (s.value === null) { return null; }
    var v = String(s.value);
    var m = /^(\d{4})-(\d{2})-(\d{2})(.*)$/.exec(v);
    if (m && m[4].length < 20) { return { date: new Date(+m[1], +m[2] - 1, +m[3]), fmt: 'iso', suffix: m[4] }; }
    m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(v);
    if (m) { return { date: new Date(+m[3], +m[1] - 1, +m[2]), fmt: 'us', padded: m[1].length === 2 || m[2].length === 2 }; }
    return null;
  }
  function fmtDate(d, info) {
    if (info.fmt === 'iso') { return iso(d) + (info.suffix || ''); }
    return (info.padded ? pad(d.getMonth() + 1) : String(d.getMonth() + 1)) + '/' + (info.padded ? pad(d.getDate()) : String(d.getDate())) + '/' + d.getFullYear();
  }
  function pagingOf(req, resp) {
    var slots = slotsOf(req);
    function find(re) { return slots.filter(function (s) { return re.test(s.key); })[0] || null; }
    var page = find(/^(page|pagenumber|pageno|pageindex|currentpage|pagenum)$/i);
    var offset = find(/^(offset|start|skip|startindex)$/i);
    var size = find(/^(limit|size|pagesize|perpage|rows|maxresults|numresults)$/i);
    var cursor = find(/^(cursor|pagecursor|nextpagecursor|nextpagetoken|pagetoken|continuationtoken|after|nextcursor)$/i);
    var year = find(/^(year|filteryear|selectedyear|purchaseyear)$/i);
    var dates = slots.filter(function (s) { return dateSlot(s); });
    var start = dates.filter(function (s) { return /start|from|begin|min|after|since/i.test(s.key); })[0];
    var end = dates.filter(function (s) { return s !== start && /end|^to$|until|max|before|through|thru/i.test(s.key); })[0];
    if (page && /^\d+$/.test(String(page.value))) { return { kind: 'page', slot: page }; }
    if (offset && /^\d+$/.test(String(offset.value))) { return { kind: 'offset', slot: offset, size: size && +size.value }; }
    if (cursor) { return { kind: 'cursor', slot: cursor }; }
    // The site's first page has no cursor variable yet: put one where its variables live (a guess, shown in diagnostics).
    if (resp && nextToken(resp.json)) {
      var host = slots.filter(function (x) { return x.where === 'qjson'; })[0] || slots.filter(function (x) { return x.where === 'body'; })[0];
      if (host) { return { kind: 'cursor', guessed: true, slot: { where: host.where, param: host.param, key: 'cursor', path: host.path.slice(0, -1).concat(['cursor']), value: null } }; }
    }
    if (start && end) { return { kind: 'dates', start: start, end: end }; }
    if (year && /^\d{4}$/.test(String(year.value))) { return { kind: 'year', slot: year }; }
    return null;
  }
  function olderThanSince(list) {
    if (FULL || !SINCE || !list.length) { return false; }
    return list.every(function (o) { var d = dateOf(o); return d && d < SINCE; });
  }

  /* ---------- 1. passive ---------- */
  function listResponses() {
    return capResponses().filter(function (r) { var l = findOrders(r.json); return l.length > 1 || (l.length === 1 && needsDetail(l[0])); });
  }
  function detailResponses() {
    return capResponses().filter(function (r) { var l = findOrders(r.json); return l.length === 1 && !needsDetail(l[0]); });
  }
  async function passive() {
    var resps = capResponses();
    var found = 0;
    resps.forEach(function (r) { found += addOrders(findOrders(r.json), channelOf(r), 'passive'); });
    if (!resps.some(function (r) { return findOrders(r.json).length; })) { throw err('SKIP', 'no purchase history response captured'); }
    return found;
  }

  /* ---------- 2. replay the site's own list request ---------- */
  async function replayList(resp) {
    var req = requestOf(resp);
    if (!req) { throw err('SKIP', 'list request not captured'); }
    var paging = pagingOf(req, resp);
    var path = '';
    try { path = scrubPath(new URL(req.url).pathname); } catch (e) { path = scrubPath(String(req.url).split('?')[0].replace(/^https?:\/\/[^/]+/, '')); }
    diag.paging = { kind: paging ? paging.kind : 'none', path: path, method: req.method,
      variables: paging ? [paging.slot && paging.slot.key, paging.start && paging.start.key, paging.end && paging.end.key].filter(Boolean).map(redactKey) : [],
      guessed: !!(paging && paging.guessed), cursorPresent: !!nextToken(resp.json), ordersFirstPage: findOrders(resp.json).length };
    if (!paging) { throw err('SKIP', 'no paging variables in the site request'); }
    var channel = channelOf(resp);
    var firstList = findOrders(resp.json);
    var pages = 0;
    var empty = 0;
    var token = nextToken(resp.json);
    var range = paging.kind === 'dates' ? { start: dateSlot(paging.start), end: dateSlot(paging.end) } : null;
    var span = range ? Math.max(1, daysBetween(range.start.date, range.end.date) + 1) : 0;
    var oldest = new Date(new Date().getFullYear() - MAX_YEARS, new Date().getMonth(), new Date().getDate());
    for (var i = 1; i <= MAX_PAGES; i++) {
      guard('replay');
      if (olderThanSince(firstList)) { trail('replay', 'since reached'); return; }
      var next;
      if (paging.kind === 'page') { next = withValue(req, paging.slot, +paging.slot.value + i); }
      if (paging.kind === 'offset') { next = withValue(req, paging.slot, +paging.slot.value + i * (paging.size || firstList.length || 10)); }
      if (paging.kind === 'cursor') { if (!token) { history.complete = !filterMode; return; } next = withValue(req, paging.slot, token); }
      if (paging.kind === 'year') { if (+paging.slot.value - i < oldest.getFullYear()) { history.complete = true; return; } next = withValue(req, paging.slot, +paging.slot.value - i); }
      if (paging.kind === 'dates') {
        var endD = addDays(range.start.date, -1 - (i - 1) * span);
        var startD = addDays(endD, -(span - 1));
        if (endD < oldest) { history.complete = true; return; }
        next = withValue(withValue(req, paging.end, fmtDate(endD, range.end)), paging.start, fmtDate(startD, range.start));
      }
      progress('Finding your trips… ' + live.listed + ' found');
      await sleep(1200 + Math.floor(Math.random() * 500));
      var json = await send(next);
      pages++;
      var list = findOrders(json);
      var added = addOrders(list, channel, 'replay');
      token = nextToken(json);
      if (paging.kind === 'dates' || paging.kind === 'year') {
        empty = list.length ? 0 : empty + 1;
        if (empty >= EMPTY_TO_STOP) { history.complete = true; break; }
      } else if (!list.length || !added) {
        history.complete = !filterMode;
        break;
      }
      if (olderThanSince(list)) { break; }
    }
    diag.paging.pages = pages;
  }
  /* ---------- 2b. the site's own filters (years, types), each paged by cursor ---------- */
  var filterMode = false;
  function arraySlot(req, re) {
    var found = null;
    function visit(o, path, depth, where, param) {
      if (found || !o || typeof o !== 'object' || depth > 4) { return; }
      Object.keys(o).forEach(function (k) {
        if (found) { return; }
        if (Array.isArray(o[k]) && re.test(k)) { found = { where: where, param: param, key: k, path: path.concat([k]), value: o[k] }; return; }
        if (o[k] && typeof o[k] === 'object' && !Array.isArray(o[k])) { visit(o[k], path.concat([k]), depth + 1, where, param); }
      });
    }
    queryPairs(req.url).forEach(function (p) { var j = parseJson(decode(p[1])); if (j) { visit(j, [], 0, 'qjson', decode(p[0])); } });
    if (!found) { visit(req.json, [], 0, 'body', null); }
    return found;
  }
  function withRaw(req, slot, value) {
    var out = { url: req.url, method: req.method, headers: req.headers, body: req.body, json: req.json };
    function put(j) {
      var o = j;
      for (var i = 0; i < slot.path.length - 1; i++) { o = o[slot.path[i]]; }
      o[slot.path[slot.path.length - 1]] = value;
      return j;
    }
    if (slot.where === 'qjson') {
      var base = String(req.url).split('?')[0];
      out.url = base + '?' + queryPairs(req.url).map(function (p) {
        return decode(p[0]) === slot.param ? p[0] + '=' + encodeURIComponent(JSON.stringify(put(parseJson(decode(p[1])) || {}))) : p.join('=');
      }).join('&');
    } else {
      out.json = put(clone(req.json) || {});
      out.body = JSON.stringify(out.json);
    }
    return out;
  }
  function filterIdsOffered() {
    var ids = [];
    capResponses().forEach(function (r) {
      (function visit(v, depth, inFilters) {
        if (!v || typeof v !== 'object' || depth > 7) { return; }
        if (Array.isArray(v)) { v.forEach(function (x) { visit(x, depth + 1, inFilters); }); return; }
        if (inFilters && typeof v.id === 'string' && (v.label !== undefined || v.title !== undefined) && ids.indexOf(v.id) < 0) { ids.push(v.id); }
        Object.keys(v).forEach(function (k) { visit(v[k], depth + 1, inFilters || /filter/i.test(k)); });
      })(r.json, 0, false);
    });
    return ids;
  }
  var TYPE_FILTERS = [[/^in-?club$/i, 'club'], [/^scan-?(and|&)?-?go$/i, 'club'], [/^online$/i, 'online'], [/^fuel$/i, 'fuel'], [/^returned?$/i, 'returned']];
  async function filterReplay(resp, req, fslot) {
    filterMode = true;
    var offered = filterIdsOffered();
    var types = [];
    offered.forEach(function (id) { TYPE_FILTERS.forEach(function (t) { if (t[0].test(id)) { types.push({ id: id, label: t[1] }); } }); });
    // Every year, even after an empty one (a quiet year says nothing about older ones).
    var years = ['year-0', 'year-1', 'year-2', 'year-3', 'year-4'];
    offered.forEach(function (id) { if (/^year-\d+$/i.test(id) && years.indexOf(id) < 0) { years.push(id); } });
    var runs = types.map(function (t) { return { id: t.id, label: t.label, year: false }; })
      .concat(years.map(function (y) { return { id: y, year: true }; }))
      .concat(offered.indexOf('all') >= 0 ? [{ id: 'all', year: false }] : []);
    diag.filterRuns = [];
    var yearsOk = true;
    for (var r = 0; r < runs.length; r++) {
      var run = runs[r];
      var stat = { id: redactKey(run.id), pages: 0, orders: 0, added: 0 };
      diag.filterRuns.push(stat);
      try {
        var base = withRaw(req, fslot, [run.id]);
        var cursorSlot = null;
        var paging = pagingOf(base, resp);
        if (paging && paging.kind === 'cursor') { cursorSlot = paging.slot; base = withValue(base, cursorSlot, null); }
        var token = null;
        for (var pg = 0; pg < MAX_PAGES; pg++) {
          guard('filters');
          progress('Finding your trips… ' + live.listed + ' found');
          await sleep(1000 + Math.floor(Math.random() * 500));
          var json = await send(pg === 0 || !cursorSlot ? base : withValue(base, cursorSlot, token));
          stat.pages++;
          var list = findOrders(json);
          stat.orders += list.length;
          if (run.label) {
            list.forEach(function (o) {
              var id = idOf(o);
              if (run.label === 'returned') { stat.returned = (stat.returned || 0) + 1; return; }
              labels[id] = run.label;
              if (orders[id] && orders[id].order && !orders[id].order._pt.channel) { orders[id].order._pt.channel = run.label; }
            });
          }
          stat.added += addOrders(list, run.label && run.label !== 'returned' ? run.label : '', 'filter');
          token = nextToken(json);
          if (!list.length || !token || !cursorSlot) { break; }
          if (olderThanSince(list)) { break; }
        }
      } catch (e) {
        if (e && (e.code === 'NEEDS_YOU' || e.code === 'STOPPED')) { throw e; }
        stat.error = scrub(String((e && e.message) || e)).slice(0, 120);
        if (run.year) { yearsOk = false; }
      }
    }
    // Complete only when every year filter was read to its end without an error.
    history.complete = FULL && yearsOk;
  }
  async function replay() {
    var resps = listResponses();
    if (!resps.length) { throw err('SKIP', 'no list response to replay'); }
    for (var f = 0; f < resps.length; f++) {
      var freq = requestOf(resps[f]);
      var fslot = freq && arraySlot(freq, /^filter(Id)?s$/i);
      if (fslot) {
        diag.paging = { kind: 'filters', variable: redactKey(fslot.key), cursorPresent: !!nextToken(resps[f].json), ordersFirstPage: findOrders(resps[f].json).length };
        await filterReplay(resps[f], freq, fslot);
        return;
      }
    }
    // One list request per channel tab (In-Club, Online), each paged back on its own.
    var seenReq = {};
    for (var i = 0; i < resps.length; i++) {
      var req = requestOf(resps[i]);
      var key = req ? req.url.split('?')[0] + '|' + channelOf(resps[i]) : '';
      if (!req || seenReq[key]) { continue; }
      seenReq[key] = true;
      await replayList(resps[i]);
    }
  }

  /* ---------- details: the site's captured detail request, only the id changed ---------- */
  var detailTemplate = null;
  function findDetailTemplate() {
    var resps = detailResponses();
    for (var i = resps.length - 1; i >= 0; i--) {
      var o = findOrders(resps[i].json)[0];
      var ids = idsOf(o);
      var req = requestOf(resps[i]);
      if (!req) { continue; }
      var where = decode(String(req.url)) + ' ' + String(req.body || '');
      var kind = Object.keys(ids).filter(function (k) { return where.indexOf(ids[k]) >= 0; })[0];
      if (kind) { return { req: req, id: String(ids[kind]), kind: kind }; }
    }
    return null;
  }
  function idKindOf(x) { var ids = x.order._pt.ids || {}; return Object.keys(ids).filter(function (k) { return ids[k] === x.id; })[0] || ''; }
  function detailFor(id) {
    var t = detailTemplate;
    var enc = encodeURIComponent(t.id);
    var swap = function (s) { return s === null || s === undefined ? s : String(s).split(t.id).join(id).split(enc).join(encodeURIComponent(id)); };
    var json = null;
    try { json = t.req.json ? JSON.parse(swap(JSON.stringify(t.req.json))) : null; } catch (e) { json = null; }
    return { url: swap(t.req.url), method: t.req.method, headers: t.req.headers, body: swap(t.req.body), json: json };
  }
  /* ---------- order detail pages (full loads), the app remembering what is pending ---------- */
  function postState(st) { STATE = st; post({ type: 'state', data: st }); }
  function detailUrl(p, idx) {
    var pat = DETAIL_PATTERNS[idx];
    var v = p && p.ids && p.ids[pat[1]];
    return v ? ORIGIN + pat[0] + encodeURIComponent(v) : null;
  }
  function nextDetailNav(pending, fromIdx) {
    for (var i = fromIdx; i < DETAIL_PATTERNS.length; i++) {
      var u = detailUrl(pending[0], i);
      if (u) { return { idx: i, url: u, orderId: pending[0].id }; }
    }
    return null;
  }
  function patternName(idx) { return DETAIL_PATTERNS[idx][0] + '{' + DETAIL_PATTERNS[idx][1] + '}'; }
  function opName(req) {
    var h = (req && req.headers) || {};
    return redactKey(h['x-apollo-operation-name'] || (/graphql\/([A-Za-z]+)/.exec(String(req && req.url)) || [])[1] || '');
  }
  /* ---------- reading an order page: embedded page data, the site's own call, then the rendered rows ---------- */
  function matchesIds(o, ids) {
    var mine = idsOf(o);
    var want = Object.keys(ids || {}).map(function (k) { return String(ids[k]); });
    return Object.keys(mine).some(function (k) { return want.indexOf(String(mine[k])) >= 0; });
  }
  /* The priced order for [ids] inside any JSON (the one with those ids first, else a single priced order). */
  function pricedOrderIn(json, ids) {
    var list = findOrders(json).filter(function (o) { return !needsDetail(o); });
    return list.filter(function (o) { return matchesIds(o, ids); })[0] || (list.length === 1 ? list[0] : null);
  }
  function embeddedJson(ids) {
    var out = [];
    try {
      var nd = document.getElementById && document.getElementById('__NEXT_DATA__');
      if (nd && nd.textContent) { var j = parseJson(nd.textContent); if (j) { out.push({ name: '__NEXT_DATA__', json: j }); } }
    } catch (e) { /* ignore */ }
    ['__NEXT_DATA__', '__APOLLO_STATE__'].forEach(function (k) { try { if (window[k] && typeof window[k] === 'object') { out.push({ name: 'window.' + k, json: window[k] }); } } catch (e) { /* ignore */ } });
    var want = Object.keys(ids || {}).map(function (k) { return String(ids[k]); });
    all('script[type="application/json"]').forEach(function (sc) {
      var t = String(sc.textContent || '');
      if (t.length < 3000000 && want.some(function (v) { return v && t.indexOf(v) >= 0; })) { var j = parseJson(t); if (j) { out.push({ name: 'script-json', json: j }); } }
    });
    return out;
  }
  /* Keys along the path from the page data's root to the order (other branches pruned), for diagnostics. */
  function pathTo(root, target) {
    var path = null;
    (function visit(v, p, depth) {
      if (path || !v || typeof v !== 'object' || depth > 10) { return; }
      if (v === target) { path = p; return; }
      if (Array.isArray(v)) { v.forEach(function (x, i) { visit(x, p.concat(['[' + i + ']']), depth + 1); }); return; }
      Object.keys(v).forEach(function (k) { visit(v[k], p.concat([redactKey(k)]), depth + 1); });
    })(root, [], 0);
    return path;
  }
  /* Item rows the order page rendered (name, quantity, price text), when no data carries them. */
  /* Rows found by their prices: price-bearing elements grouped by their nearest repeated ancestor. */
  function genericRows(dn) {
    var leaves = all('span, div, p, td, strong, b').filter(function (el) {
      var t = textOf(el);
      return t.length < 40 && /\$\s?\d+\.\d{2}/.test(t) && (!el.children || el.children.length === 0);
    });
    var rows = [];
    leaves.forEach(function (leaf) {
      var el = leaf.parentElement;
      for (var d = 0; el && d < 8; d++, el = el.parentElement) {
        var parent = el.parentElement;
        if (!parent || !parent.children) { continue; }
        var same = Array.prototype.filter.call(parent.children, function (c) { return c.tagName === el.tagName && String(c.className || '') === String(el.className || ''); });
        if (same.length >= 2) { if (rows.indexOf(el) < 0) { rows.push(el); } return; }
      }
    });
    if (rows.length && dn) { var r0 = rows[0]; dn.domPath = String(r0.tagName || '').toLowerCase() + (r0.className ? '.' + String(r0.className).split(/\s+/)[0].slice(0, 40) : ''); }
    return rows;
  }
  function renderedLines(dn) {
    var rows = all('[data-testid*="item" i], [class*="ItemRow"], [class*="item-row" i]');
    if (dn) { dn.domPath = rows.length ? 'data-testid/ItemRow' : ''; }
    if (!rows.length) { rows = genericRows(dn); }
    var out = [];
    rows.forEach(function (row) {
      var lines = String(row.innerText || row.textContent || '').split('\n').map(function (l) { return l.trim(); }).filter(Boolean);
      var cents = centsIn(lines.join(' '));
      if (!cents.length || /^(sub\s*total|tax|total|order total)\b/i.test(lines[0] || '')) { return; }
      var name = lines.filter(function (l) { return !centsIn(l).length && !/^(qty|quantity)\b/i.test(l) && l.length >= 3; })[0];
      if (!name) { return; }
      var qty = /(?:qty|quantity)\s*:?\s*(\d+)|\b(\d+)\s*x\b/i.exec(lines.join(' '));
      out.push({ name: name.slice(0, 120), quantity: qty ? +(qty[1] || qty[2]) : 1, amount: (cents[cents.length - 1] / 100).toFixed(2) });
    });
    if (dn) { dn.domRows = out.length; }
    return out;
  }
  function extractDetail(p, dn, late) {
    var ids = p.ids || {};
    var emb = embeddedJson(ids);
    for (var i = 0; i < emb.length; i++) {
      var o = pricedOrderIn(emb[i].json, ids);
      if (o) { dn.nextDataPath = pathTo(emb[i].json, o); return { order: o, source: emb[i].name }; }
    }
    if (emb.length && !dn.nextDataShape) { dn.nextDataShape = keyShape(emb[0].json, 9); }
    var resps = capResponses().concat(capPriced());
    for (var r = resps.length - 1; r >= 0; r--) {
      var co = pricedOrderIn(resps[r].json, ids);
      if (co) { return { order: co, source: 'op:' + opName(requestOf(resps[r])) }; }
    }
    var mods = resps.filter(function (x) { return /\/orchestra\/orders\/graphql\//i.test(String(x.url)); });
    if (mods.length && !dn.opShape) { dn.opShape = keyShape(mods[mods.length - 1].json, 4); dn.opSeen = opName(requestOf(mods[mods.length - 1])); }
    if (late) {
      var rendered = renderedLines(dn);
      if (rendered.length) { return { order: { items: rendered }, source: 'rendered' }; }
    }
    return null;
  }
  /* The site's own order call on this page, as a template whose order id can be swapped. */
  function detailCallFor(p) {
    var resps = capResponses();
    for (var r = resps.length - 1; r >= 0; r--) {
      var req = requestOf(resps[r]);
      if (!req || !pricedOrderIn(resps[r].json, p.ids)) { continue; }
      var where = decode(String(req.url)) + ' ' + String(req.body || '');
      var ids = p.ids || {};
      var kind = Object.keys(ids).filter(function (k) { return ids[k] && where.indexOf(ids[k]) >= 0; })[0];
      if (kind) { return { req: req, id: String(ids[kind]), kind: kind }; }
    }
    return null;
  }
  /* ---------- last resort: the receipt image (or the page itself) for on-device OCR in the app ---------- */
  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  function toBase64(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i += 3) {
      var a = bytes[i], b = bytes[i + 1], c = bytes[i + 2];
      var n = (a << 16) | ((b || 0) << 8) | (c || 0);
      out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + (i + 1 < bytes.length ? B64[(n >> 6) & 63] : '=') + (i + 2 < bytes.length ? B64[n & 63] : '=');
    }
    return out;
  }
  var MAX_ASSET = 4 * 1024 * 1024;
  function receiptSrc() {
    var img = all('img').filter(function (el) { return /receipt/i.test(attr(el, 'src') + ' ' + attr(el, 'alt')); })[0] ||
      all('[role="dialog"] img').filter(function (el) { return attr(el, 'src'); })[0];
    if (img) { return attr(img, 'src'); }
    var doc = all('iframe, embed, object, a[href]').filter(function (el) { return /\.pdf\b|application\/pdf|receipt/i.test(attr(el, 'src') + attr(el, 'data') + attr(el, 'href') + attr(el, 'type')); })[0];
    return doc ? (attr(doc, 'src') || attr(doc, 'data') || attr(doc, 'href')) : '';
  }
  /* Finds the trip's receipt (View/Print receipt) and posts it for OCR; else asks the app to render the page. */
  async function receiptForOcr(p, dn) {
    var ctl = clickables().filter(function (el) { return /^(view|print|see)\s*(your\s*)?receipt$|^receipt$/i.test(textOf(el)) || /\breceipt\b/i.test(attr(el, 'aria-label')); })[0];
    var src = '';
    if (ctl) {
      var href = String(ctl.href || '');
      if (href && (sameSite(href) || /^(blob|data):/.test(href)) && /\.(png|jpe?g|webp|pdf)\b|^(blob|data):/i.test(href)) { src = href; } else {
        try { ctl.click(); } catch (e) { /* ignore */ }
        for (var w = 0; w < 4000 && !src; w += 500) { await sleep(500); guard('receipt'); src = receiptSrc(); }
      }
    }
    if (src && !/^data:/.test(src)) { try { src = new URL(src, location.href).href; } catch (e) { /* keep */ } }
    if (src && (sameSite(src) || /^(blob|data):/.test(src))) {
      try {
        var mime = '';
        var bytes = null;
        var dm = /^data:([^;,]+)(;base64)?,(.*)$/.exec(src);
        if (dm) {
          mime = dm[1];
          if (dm[2] && dm[3].length * 0.75 <= MAX_ASSET) { post({ type: 'receiptAsset', trip: p.id, mime: mime, data: dm[3] }); dn.receiptAsset = /pdf/i.test(mime) ? 'pdf' : 'img'; return true; }
        } else {
          var resp = await withTimeout(rawFetch(src, { credentials: 'include' }), REQUEST_TIMEOUT_MS, 'receipt');
          mime = String((resp.headers && resp.headers.get && resp.headers.get('content-type')) || (/\.pdf\b/i.test(src) ? 'application/pdf' : 'image/png'));
          var buf = await withTimeout(resp.arrayBuffer(), REQUEST_TIMEOUT_MS, 'receipt body');
          bytes = new Uint8Array(buf);
        }
        if (bytes && bytes.length && bytes.length <= MAX_ASSET) {
          post({ type: 'receiptAsset', trip: p.id, mime: mime.split(';')[0], data: toBase64(bytes) });
          dn.receiptAsset = /pdf/i.test(mime) ? 'pdf' : 'img';
          return true;
        }
      } catch (e) { noteError('receipt', e); }
    }
    // No receipt file: the app photographs the order page itself (items area first).
    try { var first = all('[data-testid*="item" i]')[0]; if (first && first.scrollIntoView) { first.scrollIntoView({ block: 'start' }); } } catch (e) { /* ignore */ }
    window.__ptSamsRenderDone = window.__ptSamsRenderDone || {};
    post({ type: 'renderRequest', trip: p.id });
    dn.receiptAsset = ctl ? 'printable' : 'page-render';
    // Stay on this page until the app has photographed it (tiles), at most 45 s.
    for (var rw = 0; rw < 45000 && !window.__ptSamsRenderDone[p.id]; rw += 500) { await sleep(500); }
    dn.ocrTiles = window.__ptSamsRenderDone[p.id] || 0;
    return true;
  }
  /* The order page's main text (nav, header and footer left out), parsed by the app; waits for its answer. */
  function mainText() {
    var root = (document.querySelector && (document.querySelector('main') || document.querySelector('[role="main"]'))) || document.body;
    var text = String((root && root.innerText) || '');
    if (root === document.body) {
      all('header, nav, footer').forEach(function (el) {
        String(el.innerText || '').split('\n').map(function (l) { return l.trim(); }).filter(Boolean).forEach(function (l) { text = text.split('\n').filter(function (x) { return x.trim() !== l; }).join('\n'); });
      });
    }
    return text.slice(0, 50000);
  }
  async function textForApp(p, dn) {
    var text = mainText();
    if (text.replace(/\s+/g, '').length < 20) { return null; }
    window.__ptSamsTextResult = window.__ptSamsTextResult || {};
    post({ type: 'pageText', trip: p.id, text: text });
    for (var w = 0; w < 8000 && !window.__ptSamsTextResult[p.id]; w += 500) { await sleep(500); }
    var r = window.__ptSamsTextResult[p.id] || null;
    dn.textParse = r ? { lines: r.lines || 0, sumMatches: !!r.sum } : { lines: 0, sumMatches: false, noAnswer: true };
    return r;
  }

  /* On an order page the app opened: price this trip, repeat the site's call for the others (no navigation),
   * else open the next pending trip's page; at the end go back to the orders list. */
  async function detailPage() {
    var nav = STATE.nav;
    var pending = (STATE.pending || []).slice();
    var results = (STATE.results || []).slice();
    var current = pending.filter(function (p) { return p.id === nav.orderId; })[0] || { id: nav.orderId, ids: {} };
    var dn = diag.detailNav = { pattern: patternName(nav.idx), worked: false, priced: 0, unpriced: 0 };
    var wantValue = (current.ids || {})[DETAIL_PATTERNS[nav.idx][1]] || current.id;
    dn.redirected = decode(String(location.pathname || '')).indexOf(String(wantValue)) < 0;
    var found = null;
    for (var w = 0; w <= 15000 && !found; w += 500) {
      guard('detail-page');
      found = extractDetail(current, dn, w >= 5000);
      if (!found) { await sleep(500); }
    }
    function result(p, source, ok) {
      results.push({ trip: '…' + String(p.id).slice(-3), tries: p.tries || 0, pattern: dn.pattern, redirected: dn.redirected, source: source || '', priced: ok,
        textParse: dn.textParse || null, domRows: { count: dn.domRows || 0, path: dn.domPath || '' }, ocrTiles: { count: dn.ocrTiles || 0 } });
      dn.textParse = null;
      dn.domRows = 0;
      dn.ocrTiles = 0;
    }
    function post1(o, p) {
      var w1 = wrap(o, '', 'detail');
      w1._pt.id = p.id; // the trip's own id, so its prices merge into the saved trip
      w1._pt.ids = p.ids || {};
      pendingPost.push(w1);
      dn.priced++;
      live.details++;
      flush(false);
    }
    var rest = pending.filter(function (p) { return p.id !== current.id; });
    var textRes = !found && !dn.redirected ? await textForApp(current, dn) : null;
    if (textRes && textRes.lines > 0) {
      // The page's own text, parsed in the app.
      result(current, 'page-text', true);
      dn.priced++;
    } else if (!found && !dn.redirected && await receiptForOcr(current, dn)) {
      // Read by OCR in the app (medium confidence); this page has no structured prices.
      result(current, 'receipt-ocr:' + dn.receiptAsset, null);
    } else if (!found) {
      var next = nextDetailNav([current], nav.idx + 1);
      trail('detail-page', 'none', dn.pattern);
      if (next && ATTEMPT < MAX_ATTEMPT) { postState({ pending: pending, nav: next, results: results }); return { navigate: next.url }; }
      result(current, '', false);
      dn.unpriced++;
      detailFailures++;
    } else {
      dn.worked = true;
      dn.source = found.source;
      post1(found.order, current);
      result(current, found.source, true);
      // The site's own call for this order: repeat it for the others with only the order id changed.
      detailTemplate = detailCallFor(current);
      dn.op = detailTemplate ? opName(detailTemplate.req) : '';
      var unreached = [];
      for (var i = 0; i < rest.length; i++) {
        var targetId = detailTemplate && rest[i].ids && rest[i].ids[detailTemplate.kind];
        if (!targetId) { unreached.push(rest[i]); continue; }
        guard('details');
        progress('Reading purchase history… ' + (i + 2) + ' of ' + pending.length + ' trips', i + 2, pending.length);
        try {
          await sleep(1000 + Math.floor(Math.random() * 500));
          var d = pricedOrderIn(await send(detailFor(targetId)), rest[i].ids);
          if (d) { post1(d, rest[i]); result(rest[i], 'replay', true); } else { unreached.push(rest[i]); }
        } catch (e) {
          if (e && (e.code === 'NEEDS_YOU' || e.code === 'STOPPED')) { throw e; }
          noteError('detail', e);
          unreached.push(rest[i]);
        }
      }
      rest = unreached;
    }
    flush(true);
    dn.trips = results;
    // Trips still pending: their own page next, one every 2 to 3 s (the pattern that worked first).
    if (rest.length && ATTEMPT < MAX_ATTEMPT) {
      var nextNav = nextDetailNav(rest, found ? nav.idx : 0);
      if (nextNav) {
        postState({ pending: rest, nav: nextNav, results: results });
        await sleep(2000 + Math.floor(Math.random() * 1000));
        return { navigate: nextNav.url };
      }
    }
    rest.forEach(function (p) { result(p, '', false); dn.unpriced++; detailFailures++; });
    dn.trips = results;
    trail('detail-page', dn.priced ? 'ok' : 'none', dn.priced + ' priced');
    postState({ results: results });
    return { back: true };
  }

  async function details() {
    var todo = orderList.filter(function (x) { return !x.detailed && x.id.charAt(0) !== '#'; });
    if (!todo.length) { return; }
    detailTemplate = findDetailTemplate();
    var ui = [];
    for (var i = 0; i < todo.length; i++) {
      guard('details');
      var x = todo[i];
      progress('Reading purchase history… ' + (i + 1) + ' of ' + todo.length + ' trips', i + 1, todo.length);
      var targetId = detailTemplate && ((x.order._pt.ids || {})[detailTemplate.kind] || (detailTemplate.kind === idKindOf(x) ? x.id : ''));
      if (!detailTemplate || !targetId) { ui.push(x); continue; }
      try {
        await sleep(1000 + Math.floor(Math.random() * 500));
        var json = await send(detailFor(targetId));
        var d = findOrders(json).filter(function (o) { return !needsDetail(o); })[0];
        if (!d) { throw err('SHAPE', 'detail without lines'); }
        x.order = merge(x.order, wrap(d, x.order._pt.channel, 'detail'));
        x.detailed = true;
        live.details++;
        pendingPost.push(x.order);
        flush(false);
      } catch (e) {
        if (e && (e.code === 'NEEDS_YOU' || e.code === 'STOPPED')) { throw e; }
        noteError('detail', e);
        ui.push(x);
      }
    }
    flush(true);
    if (ui.length) { await uiDetails(ui); }
  }

  /* ---------- 3. the rendered list, and opening trips in the site's own UI ---------- */
  var MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];
  var DETAIL_BUTTON = /^(view|see)\s*(order\s*)?(details?|receipt)$|^(order|receipt|trip)\s*details$/i;
  var LOAD_MORE = /^(load|show|view|see)\s*more(\s*(orders|purchases|trips))?$|^next$/i;
  function datesIn(text) {
    var out = [];
    var m;
    var us = /\b(\d{1,2})\/(\d{1,2})\/(\d{4}|\d{2})\b/g;
    while ((m = us.exec(text))) { var y = +m[3]; if (y < 100) { y += 2000; } out.push(iso(new Date(y, +m[1] - 1, +m[2]))); }
    var words = /\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2}),?\s+(\d{4})\b/gi;
    while ((m = words.exec(text))) { out.push(iso(new Date(+m[3], MONTHS.indexOf(m[1].toLowerCase()), +m[2]))); }
    return out;
  }
  function centsIn(text) {
    var out = [];
    var m;
    var re = /(-?)\$\s?\(?(-?)([\d,]+\.\d{2})/g;
    while ((m = re.exec(text))) { out.push((m[1] || m[2] ? -1 : 1) * Math.round(parseFloat(m[3].replace(/,/g, '')) * 100)); }
    return out;
  }
  function detailButtons() { return clickables().filter(function (el) { return DETAIL_BUTTON.test(textOf(el)) || /view (order )?details|view receipt/i.test(attr(el, 'aria-label')); }); }
  function rowText(button, buttons) {
    var el = button.parentElement;
    for (var depth = 0; el && depth < 8; depth++, el = el.parentElement) {
      var t = textOf(el);
      if (datesIn(t).length && centsIn(t).length) {
        var others = buttons.filter(function (b) { return b !== button && typeof el.contains === 'function' && el.contains(b); });
        return others.length ? null : t;
      }
    }
    return null;
  }
  function rowOrder(text, channel) {
    var m = /(?:order|receipt|transaction|tc|trip|visit)\s*(?:#|number|no\.?)?\s*:?\s*([A-Z0-9][A-Z0-9-]{5,})/i.exec(text);
    var date = datesIn(text)[0];
    var cents = centsIn(text)[0];
    var ch = channel || (/online|deliver|ship|pickup/i.test(text) ? 'online' : /club/i.test(text) ? 'club' : '');
    return { _pt: { id: m ? m[1] : 'dom-' + date + '-' + cents, date: date, channel: ch, src: 'dom' }, total: (cents / 100).toFixed(2) };
  }
  function readRows(channel) {
    var buttons = detailButtons();
    var rows = [];
    buttons.forEach(function (b) {
      var t = rowText(b, buttons);
      if (t) { rows.push({ button: b, text: t, order: rowOrder(t, channel) }); }
    });
    return rows;
  }
  async function loadAll(channel) {
    var clicks = 0;
    var rows = readRows(channel);
    while (clicks < LOAD_MORE_MAX) {
      guard('load-more');
      if (olderThanSince(rows.map(function (r) { return { date: r.order._pt.date }; }))) { break; }
      var more = clickables().filter(function (el) { return LOAD_MORE.test(textOf(el)); })[0];
      if (!more) { history.complete = true; break; }
      more.click();
      clicks++;
      var grew = false;
      for (var w = 0; w < 6 && !grew; w++) { await sleep(500); grew = readRows(channel).length > rows.length; }
      if (!grew) { break; }
      rows = readRows(channel);
      progress('Finding your trips… ' + rows.length + ' found');
    }
    diag.dom.loadMore = (diag.dom.loadMore || 0) + clicks;
    return rows;
  }
  /* Lines the site rendered for an opened trip: "Item # 123456" with a name and a price nearby. */
  function domLines(newText) {
    var lines = newText.split('\n').map(function (l) { return l.trim(); }).filter(Boolean);
    var out = [];
    for (var i = 0; i < lines.length; i++) {
      var m = /item\s*#?\s*:?\s*(\d{4,})/i.exec(lines[i]);
      if (!m) { continue; }
      var desc = lines[i].replace(m[0], '').trim();
      for (var b = i - 1; !desc && b >= Math.max(0, i - 2); b--) { if (!centsIn(lines[b]).length && !/item\s*#/i.test(lines[b])) { desc = lines[b]; } }
      var windowText = lines.slice(i, i + 4).join(' ');
      var qty = /(?:qty|quantity)\s*:?\s*(-?\d+)/i.exec(windowText);
      var cents = centsIn(windowText)[0];
      if (cents === undefined) { continue; }
      out.push({ itemNumber: m[1], description: desc.slice(0, 120), quantity: qty ? +qty[1] : 1, amount: (cents / 100).toFixed(2) });
      var savings = /(instant\s*savings|savings)[^$]*\$\s?([\d,]+\.\d{2})/i.exec(lines.slice(i + 1, i + 4).join(' '));
      if (savings) { out.push({ itemNumber: m[1], description: 'INSTANT SAVINGS', amount: '-' + savings[2] }); }
    }
    return out;
  }
  function closeDetail(before) {
    try {
      var closer = clickables().filter(function (el) { return /^close\b/i.test(attr(el, 'aria-label')) || /^(close|back|\u00d7|\u2715|done)$/i.test(textOf(el)); }).pop();
      if (closer) { closer.click(); }
      if (String(location.href || '') !== before && window.history && typeof window.history.back === 'function') { window.history.back(); }
    } catch (e) { /* ignore */ }
  }
  async function openInSite(row, x) {
    var before = String(location.href || '');
    var textBefore = bodyText();
    var seen = capResponses();
    try { if (typeof row.button.scrollIntoView === 'function') { row.button.scrollIntoView({ block: 'center' }); } } catch (e) { /* ignore */ }
    row.button.click();
    var detail = null;
    for (var waited = 0; waited < UI_WAIT_MS && !detail; waited += 500) {
      await sleep(500);
      guard('ui-detail');
      var fresh = capResponses().filter(function (r) { return seen.indexOf(r) < 0; });
      for (var k = 0; k < fresh.length && !detail; k++) {
        var withLines = findOrders(fresh[k].json).filter(function (o) { return !needsDetail(o); });
        detail = withLines.filter(function (o) { return idOf(o) === x.id; })[0] || (withLines.length === 1 ? withLines[0] : null);
      }
      if (!detail && waited >= 1500) {
        var old = {};
        textBefore.split('\n').forEach(function (l) { old[l.trim()] = true; });
        var lines = domLines(bodyText().split('\n').filter(function (l) { return !old[l.trim()]; }).join('\n'));
        if (lines.length) { detail = { items: lines }; }
      }
    }
    closeDetail(before);
    return detail;
  }
  function rowFor(x, rows) {
    // An order card link carrying one of the order's ids (single-page apps open it without a page load).
    var ids = x.order._pt.ids || {};
    var link = all('a[href]').filter(function (a) {
      var h = String(a.href || '');
      return sameSite(h) && Object.keys(ids).some(function (k) { return h.indexOf(ids[k]) >= 0 || h.indexOf(encodeURIComponent(ids[k])) >= 0; });
    })[0];
    if (link) { return { button: link, text: textOf(link), order: x.order }; }
    var id = String(x.id);
    var byId = rows.filter(function (r) { return id.length >= 6 && r.text.indexOf(id) >= 0; });
    if (byId.length === 1) { return byId[0]; }
    var p = x.order._pt;
    var cents = Math.round(Math.abs(parseFloat(String(str(x.order, TOTAL_KEYS) || '0').replace(/[^0-9.-]/g, '')) || 0) * 100);
    var hits = rows.filter(function (r) { return p.date && datesIn(r.text).indexOf(p.date) >= 0 && (!cents || centsIn(r.text).map(Math.abs).indexOf(cents) >= 0); });
    return hits.length === 1 ? hits[0] : null;
  }
  async function uiDetails(list) {
    var ui = diag.uiDetail = { tried: 0, filled: 0, notListed: 0, noResponse: 0 };
    var rows = readRows('');
    for (var i = 0; i < list.length && ui.tried < UI_MAX; i++) {
      guard('ui-detail');
      var x = list[i];
      var row = rowFor(x, rows);
      if (!row) { ui.notListed++; detailFailures++; live.detailFailures++; continue; }
      ui.tried++;
      progress('Reading purchase history… ' + (i + 1) + ' of ' + list.length + ' trips', i + 1, list.length);
      var d = await openInSite(row, x);
      if (d) {
        x.order = merge(x.order, wrap(d, x.order._pt.channel, 'ui'));
        x.detailed = true;
        ui.filled++;
        live.details++;
        pendingPost.push(x.order);
        flush(false);
      } else {
        ui.noResponse++;
        detailFailures++;
        live.detailFailures++;
      }
      await sleep(UI_GAP_MS);
      rows = readRows('');
    }
    flush(true);
    trail('ui-detail', ui.filled ? 'ok' : 'none', ui.filled + ' of ' + list.length);
  }
  async function dom() {
    var tabs = channelTabs();
    var passes = tabs.length ? tabs : [{ el: null, channel: '' }];
    var found = 0;
    for (var t = 0; t < passes.length; t++) {
      guard('dom');
      if (passes[t].el) { await clickTab(passes[t]); }
      var rows = await loadAll(passes[t].channel);
      diag.dom.rows = (diag.dom.rows || 0) + rows.length;
      found += addOrders(rows.map(function (r) { return r.order; }), passes[t].channel, 'dom');
      // Open this tab's trips now, while their rows are on screen.
      if (!findDetailTemplate()) {
        var todo = orderList.filter(function (x) { return !x.detailed && x.order._pt.src === 'dom' && (x.order._pt.channel || '') === passes[t].channel; });
        if (todo.length) { await uiDetails(todo); }
      }
    }
    if (!found && !orderList.length) {
      if (/no (purchases|orders|trips)|haven.t (made|placed) any/i.test(bodyText())) { history.complete = true; trail('dom', 'empty history'); return 0; }
      throw err('SKIP', 'no purchase rows on the page');
    }
    return found;
  }

  /* ---------- In-Club and Online tabs ---------- */
  function channelTabs() {
    var out = [];
    clickables().forEach(function (el) {
      var t = textOf(el);
      if (/^in[\s-]?club( purchases)?$/i.test(t) && !out.some(function (x) { return x.channel === 'club'; })) { out.push({ el: el, channel: 'club', label: 'In-Club' }); }
      if (/^online( orders| purchases)?$/i.test(t) && !out.some(function (x) { return x.channel === 'online'; })) { out.push({ el: el, channel: 'online', label: 'Online' }); }
    });
    return out;
  }
  async function clickTab(tab) {
    var seen = capResponses();
    function fresh() { return capResponses().filter(function (r) { return seen.indexOf(r) < 0; }); }
    tab.el.click();
    for (var w = 0; w < TAB_WAIT_MS; w += 500) {
      await sleep(500);
      guard('tab');
      if (fresh().length && w >= 1000) { break; }
    }
    fresh().forEach(function (r) { if (!r._ptChannel) { r._ptChannel = tab.channel; } });
  }
  async function waitForSite() {
    for (var waited = 0; waited <= WAIT_SITE_MS; waited += 500) {
      guard('wait');
      if (listResponses().length || detailButtons().length) { trail('wait-site', 'ready', waited + ' ms'); return; }
      if (waited >= 3000 && ordersContainer()) { trail('wait-site', 'container', ordersContainer()); return; }
      if (waited % 5000 === 0) { progress('Waiting for Sam\'s Club to load your purchases…'); }
      await sleep(500);
    }
    trail('wait-site', 'timeout');
  }

  async function tryStrategy(name, fn) {
    live.strategy = name;
    postLive(true);
    var before = live.listed;
    try {
      await fn();
      trail(name, 'ok', (live.listed - before) + ' trip(s)');
      return true;
    } catch (e) {
      if (e && (e.code === 'NEEDS_YOU' || e.code === 'STOPPED')) { throw e; }
      var msg = String((e && e.message) || e);
      trail(name, e && e.code === 'SKIP' ? 'skip' : 'fail', msg.replace(/^SKIP: /, ''));
      if (!e || e.code !== 'SKIP') { noteError(name, e); log(name + ' failed: ' + msg.slice(0, 160)); }
      return false;
    }
  }

  function captureSummary() {
    var reqs = capRequests();
    return {
      requests: reqs.length,
      responses: capResponses().length,
      sites: reqs.slice(-10).map(function (r) {
        var path = '';
        try { path = new URL(r.url).pathname; } catch (e) { path = String(r.url || '').split('?')[0].replace(/^https?:\/\/[^/]+/, ''); }
        var qjson = null;
        queryPairs(r.url).forEach(function (p) { var j = parseJson(decode(p[1])); if (j && !qjson) { qjson = keyShape(j, 3); } });
        return { path: scrubPath(path), method: r.method, via: r.via, status: r.status, queryKeys: queryPairs(r.url).map(function (p) { return redactKey(decode(p[0])); }).slice(0, 15), variables: qjson,
          body: r.json ? keyShape(r.json, 1) : null, headerNames: Object.keys(r.headers || {}).slice(0, 20) };
      }),
      shapes: capResponses().slice(-6).map(function (r) {
        var path = '';
        try { path = new URL(r.url).pathname; } catch (e) { path = String(r.url || '').split('?')[0]; }
        return { path: scrubPath(path), status: r.status, orders: findOrders(r.json).length, keys: keyShape(r.json, 0) };
      })
    };
  }
  var CONTAINERS = ['[data-testid*="order" i]', '[class*="order-list" i]', '[class*="OrderList"]', '[class*="purchase-history" i]', '[class*="PurchaseHistory"]', '[role="list"]', 'main ul'];
  /* The orders list container on the page (its selector only), or ''. */
  function ordersContainer() {
    for (var i = 0; i < CONTAINERS.length; i++) { if (all(CONTAINERS[i]).length) { return CONTAINERS[i]; } }
    return '';
  }
  /* Filter ids and labels the site offers (digits scrubbed), from its purchase history response. */
  function filtersSeen() {
    var out = [];
    capResponses().forEach(function (r) {
      (function visit(v, depth, inFilters) {
        if (!v || typeof v !== 'object' || depth > 6 || out.length >= 30) { return; }
        if (Array.isArray(v)) { v.forEach(function (x) { visit(x, depth + 1, inFilters); }); return; }
        if (inFilters) {
          var label = str(v, ['label', 'title', 'name', 'displayName', 'text']);
          var id = str(v, ['id', 'value', 'key', 'filterId', 'type']);
          if (label || id) { out.push({ id: redactKey(id).slice(0, 40), label: String(label).replace(/\d/g, '#').slice(0, 40), selected: v.selected === true || v.isSelected === true || v.active === true }); }
        }
        Object.keys(v).forEach(function (k) { visit(v[k], depth + 1, inFilters || /filter/i.test(k)); });
      })(r.json, 0, false);
    });
    return out;
  }
  function pageDiag() {
    return {
      path: scrubPath(location.pathname),
      title: String(document.title || '').replace(/\d/g, '#').slice(0, 80),
      passwordField: !!(document.querySelector && document.querySelector('input[type="password"]')),
      signedInCues: signedInCues(),
      signedOutCues: signedOutCues(),
      ordersContainer: ordersContainer(),
      detailButtons: detailButtons().length,
      cards: all('[class*="order-card" i], [data-testid*="order-card" i], [class*="OrderCard"]').length,
      bridge: typeof window.PriceTrackBridge,
      siteAnswered: siteAnswered()
    };
  }
  function opsSeen() {
    var ops = [];
    capRequests().forEach(function (r) {
      var h = r.headers || {};
      var name = h['x-apollo-operation-name'] || (/graphql\/([A-Za-z]+)/.exec(String(r.url)) || [])[1] || '';
      if (name && ops.indexOf(redactKey(name)) < 0) { ops.push(redactKey(name)); }
    });
    return ops;
  }
  function sendDiag() {
    try { diag.capture = captureSummary(); } catch (e) { diag.capture = { error: String(e && e.name).slice(0, 40) }; }
    try {
      diag.page = pageDiag();
      diag.operations = opsSeen();
      diag.filters = filtersSeen();
      diag.detailOpSeen = !!findDetailTemplate();
      diag.apiOps = (cap().ops || []).slice(0, 40);
      diag.pricedShapes = capPriced().map(function (r) { return { op: opName(requestOf(r)), keys: keyShape(r.json, 5) }; });
      // The first item line the site sent, fully expanded (keys and types only).
      var firstLine = null;
      capResponses().forEach(function (r) { findOrders(r.json).forEach(function (o) { if (!firstLine && linesOf(o).length) { firstLine = linesOf(o)[0]; } }); });
      diag.itemShape = firstLine ? keyShape(firstLine, 0) : null;
      diag.orderShape = (function () { var o = null; capResponses().forEach(function (r) { o = o || findOrders(r.json)[0]; }); return o ? keyShape(o, 0) : null; })();
      diag.ordersPerResponse = capResponses().slice(-6).map(function (r) { return findOrders(r.json).length; });
    } catch (e) { diag.pageError = String(e && e.name).slice(0, 40); }
    diag.counts = { listed: live.listed, posted: live.posted, details: live.details, detailFailures: detailFailures, known: knownSkipped };
    diag.history = { oldest: history.oldest, complete: history.complete };
    post({ type: 'diag', data: diag });
  }

  (async function main() {
    try {
      postLive(true);
      progress('Checking your Sam\'s Club sign-in…');
      guard('start');
      diag.signedOutCues = signedOutCues();
      if (diag.signedOutCues.length) { throw err('NOT_SIGNED_IN', 'Sign in to Sam\'s Club first.'); }
      if (STATE.nav && STATE.nav.url) {
        var dr = await detailPage();
        if (dr.navigate) {
          sendDiag();
          post({ type: 'navigate', url: dr.navigate });
          try { location.assign(dr.navigate); } catch (e) { noteError('navigate', e); }
          return;
        }
        live.state = 'finished';
        postLive(true);
        sendDiag();
        post({ type: 'done', count: total, strategy: 'detail-page', detailFailures: detailFailures });
        // Back to the orders list, where the member started.
        if (dr.back) { try { location.assign(ORIGIN + '/en/orders'); } catch (e) { /* stay */ } }
        return;
      }
      if (!onHistoryPage() && ATTEMPT < MAX_ATTEMPT) {
        var link = historyLink();
        if (!link && await openAccountMenu()) { guard('account-menu'); link = historyLink(); }
        diag.dom.historyLink = !!link;
        var target = link || CANDIDATES[Math.min(ATTEMPT - 1, CANDIDATES.length - 1)];
        trail('navigate', link ? 'account-menu link' : 'fallback', scrubPath(target.replace(ORIGIN, '')));
        progress('Opening your purchase history…');
        sendDiag();
        post({ type: 'navigate', url: target });
        // A full page load (not a client-side route), so the app sees it load and runs the importer there.
        try { location.assign(target); } catch (e) { noteError('navigate', e); }
        return;
      }
      await waitForSite();
      var tabs = channelTabs();
      diag.dom.tabs = tabs.map(function (t) { return t.label; });
      for (var i = 0; i < tabs.length; i++) { await clickTab(tabs[i]); }
      var p = await tryStrategy('passive', passive);
      var r = await tryStrategy('replay', replay);
      if (!p && !r) { await tryStrategy('dom', dom); } else if (!r && FULL) { history.complete = false; }
      flush(true);
      // Saved trips still waiting for prices (from the app): read on every sync, even when the list has nothing new.
      var tries = {};
      (STATE.pending || []).forEach(function (p) {
        if (!p || !p.id) { return; }
        tries[p.id] = p.tries || 0;
        var have = orders[p.id];
        if (have && have.order) {
          Object.keys(p.ids || {}).forEach(function (k) { if (!have.order._pt.ids[k]) { have.order._pt.ids[k] = p.ids[k]; } });
        } else if (!have) {
          orders[p.id] = { id: p.id, order: { _pt: { id: p.id, ids: p.ids || {}, date: '', channel: '', src: 'pending' } }, detailed: false };
          orderList.push(orders[p.id]);
        }
      });
      await details();
      flush(true);
      // Trips still without prices and no way to read them here: open an order's own page (a full load).
      var unpriced = orderList.filter(function (x) { return !x.detailed && x.id.charAt(0) !== '#'; });
      diag.detailSkipped = !unpriced.length ? 'nothing pending' : findDetailTemplate() ? 'detail call replayed' : ATTEMPT >= MAX_ATTEMPT ? 'attempt limit' : '';
      if (unpriced.length && !findDetailTemplate() && ATTEMPT < MAX_ATTEMPT) {
        var pend = unpriced.slice(0, 40).map(function (x) { return { id: x.id, ids: x.order._pt.ids || {}, tries: tries[x.id] || 0 }; });
        var nav0 = nextDetailNav(pend, 0);
        if (!nav0) { diag.detailSkipped = 'no id for order pages'; }
        if (nav0) {
          if (FULL) { post({ type: 'history', oldest: history.oldest || '', complete: history.complete }); }
          postState({ pending: pend, nav: nav0 });
          trail('detail-nav', 'start', patternName(nav0.idx));
          sendDiag();
          post({ type: 'navigate', url: nav0.url });
          try { location.assign(nav0.url); } catch (e) { noteError('navigate', e); }
          return;
        }
      }
      var used = diag.strategies.filter(function (s, k) { return diag.trail.some(function (t) { return t.s === s && t.r === 'ok'; }) && diag.strategies.indexOf(s) === k; });
      if (!orderList.length && !knownSkipped && !history.complete) {
        // The guessed page had nothing: try the next guess once, else report that the site changed.
        var at = CANDIDATES.indexOf(String(location.href || '').split('?')[0]);
        if (at >= 0 && at + 1 < CANDIDATES.length && ATTEMPT < MAX_ATTEMPT) {
          trail('navigate', 'fallback', scrubPath(CANDIDATES[at + 1].replace(ORIGIN, '')));
          sendDiag();
          post({ type: 'navigate', url: CANDIDATES[at + 1] });
          try { location.assign(CANDIDATES[at + 1]); } catch (e) { noteError('navigate', e); }
          return;
        }
        throw err('SITE_CHANGED', 'Signed in, but no purchases could be read.');
      }
      if (FULL) { post({ type: 'history', oldest: history.oldest || '', complete: history.complete }); }
      live.state = 'finished';
      postLive(true);
      sendDiag();
      post({ type: 'done', count: total, strategy: used.join('+').slice(0, 40), detailFailures: detailFailures });
    } catch (e) {
      if (e && e.code === 'STOPPED') {
        flush(true);
        live.state = 'finished';
        sendDiag();
        post({ type: 'done', count: total, strategy: 'stopped', detailFailures: detailFailures });
        return;
      }
      // After a human check nothing more is posted (receipts listed before it are kept).
      if (e && e.code !== 'NEEDS_YOU') { flush(true); }
      var message = scrub(String((e && e.message) || e));
      live.state = e && e.code === 'NEEDS_YOU' ? 'needs-you' : 'failed';
      noteError('main', e);
      log('Import stopped: ' + message.slice(0, 140));
      postLive(true);
      sendDiag();
      post({ type: 'error', message: message, partialCount: total });
    } finally {
      window.__ptSamsImportRunning = false;
    }
  })();
  } catch (e) {
    // A failure before the run started is still visible to the app.
    window.__ptSamsImportRunning = false;
    post({ type: 'error', message: 'SCRIPT: ' + String((e && e.name) || 'Error') + ' ' + String((e && e.message) || e).replace(/\d{4,}/g, '<n>').slice(0, 200) });
  }
})();
