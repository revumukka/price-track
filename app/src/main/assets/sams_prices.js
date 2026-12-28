/*
 * Price Track: reads one Sam's Club item's price and Instant Savings badge from the samsclub.com
 * page open in the app's hidden WebView. Runs inside www.samsclub.com only (origin-restricted
 * bridge). It never clicks, types or solves anything: on a human check or sign-in wall it reports
 * that and stops.
 *
 * Posts PriceTrackBridge.postMessage(JSON) once:
 *   {type:'prices', items:[...], url, title, challenge, apiTexts:[...], pageText, jsonLd:[...]}
 * apiTexts are the site's own product/search responses captured in the page by sams_capture.js
 * (only those mentioning the item number). Placeholder replaced by the app: __ITEMS__.
 */
(function () {
  'use strict';
  var BRIDGE = window.PriceTrackBridge;
  if (!BRIDGE) { return; }
  var ITEMS = __ITEMS__;
  var MAX_WAIT_MS = 9000;
  var STEP_MS = 600;
  var MAX_API = 1500000;
  var MAX_TEXT = 100000;
  var CHALLENGE = /are you (a )?human|press\s*(&|and)\s*hold|verify (that )?you are (a )?human|robot or human|you have been blocked|access to this page has been blocked|you are now in line/i;
  var started = Date.now();

  function post(msg) { try { BRIDGE.postMessage(JSON.stringify(msg)); } catch (e) { /* bridge unavailable */ } }
  function mentions(text) {
    return ITEMS.some(function (n) { return new RegExp('(^|[^0-9])0*' + n + '([^0-9]|$)').test(text); });
  }
  function labeled(text) {
    return ITEMS.some(function (n) { return new RegExp('item\\s*#?\\s*:?\\s*0*' + n + '([^0-9]|$)', 'i').test(text); });
  }
  function pageText() { try { return (document.body && document.body.innerText || '').slice(0, MAX_TEXT); } catch (e) { return ''; } }
  function jsonLd() {
    var out = [];
    try {
      var nodes = document.querySelectorAll('script[type="application/ld+json"]');
      for (var i = 0; i < nodes.length && i < 10; i++) {
        var t = nodes[i].textContent || '';
        if (t.length < 200000 && mentions(t)) { out.push(t); }
      }
    } catch (e) { /* ignore */ }
    return out;
  }
  function onScreen(el) {
    try {
      var r = el.getBoundingClientRect && el.getBoundingClientRect();
      if (!r || r.width < 20 || r.height < 20 || r.bottom <= 0 || r.right <= 0) { return false; }
      var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
      return !st || (st.display !== 'none' && st.visibility !== 'hidden');
    } catch (e) { return false; }
  }
  /* Only a real check: its own path, a visible check element, or a page that is nothing but the check. */
  function isChallenge(text) {
    try {
      if (/^\/(are-you-human|blocked)(\/|$)/i.test(location.pathname)) { return true; }
      var cap = window.__ptSamsCaptured;
      if (cap && cap.okAt) { return false; }
      var els = document.querySelectorAll ? Array.prototype.slice.call(document.querySelectorAll('#px-captcha, iframe') || []) : [];
      if (els.some(function (el) { return (el.id === 'px-captcha' || /captcha|perimeterx|hcaptcha|challenge|\/px\//i.test(String(el.src || ''))) && onScreen(el); })) { return true; }
    } catch (e) { /* ignore */ }
    return CHALLENGE.test((document.title || '') + ' ' + text.slice(0, 4000)) && text.length < 1500;
  }
  function apiTexts() {
    var cap = window.__ptSamsCaptured;
    var list = cap && Array.isArray(cap.products) ? cap.products : [];
    var out = [];
    var total = 0;
    list.forEach(function (r) {
      if (!r || typeof r.text !== 'string' || !mentions(r.text) || total + r.text.length > MAX_API) { return; }
      total += r.text.length;
      out.push(r.text);
    });
    return out;
  }
  function report(final) {
    var text = pageText();
    var challenge = isChallenge(text);
    var api = apiTexts();
    var ld = jsonLd();
    if (!(challenge || api.length || ld.length || labeled(text)) && !final) { return false; }
    post({ type: 'prices', items: ITEMS, url: location.href, title: document.title || '', challenge: challenge,
      apiTexts: challenge ? [] : api, pageText: challenge ? '' : text, jsonLd: challenge ? [] : ld });
    return true;
  }
  (function tick() {
    var done = Date.now() - started >= MAX_WAIT_MS;
    // Give the site a moment to render the badge even after the item number appears.
    if (Date.now() - started >= 1800 && report(done)) { return; }
    if (done) { report(true); return; }
    setTimeout(tick, STEP_MS);
  })();
})();
