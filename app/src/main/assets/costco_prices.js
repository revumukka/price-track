/*
 * Price Track: reads one item's price from the costco.com page that is open in the app's WebView.
 * Runs inside www.costco.com only (the bridge is origin-restricted). It never clicks, types or
 * solves anything: on a challenge, queue or sign-in wall it reports that and stops.
 *
 * Posts PriceTrackBridge.postMessage(JSON) once:
 *   {type:'prices', items:[...], url, title, challenge, apiTexts:[...], pageText, jsonLd:[...], breadcrumb:[...], heading}
 * apiTexts are the site's own search/product API responses captured in the page by
 * costco_capture.js (only those mentioning one of the item numbers). Nothing else leaves the page.
 * Placeholder replaced by the app: __ITEMS__ (a JSON array of item numbers).
 */
(function () {
  'use strict';
  var BRIDGE = window.PriceTrackBridge;
  if (!BRIDGE) { return; }
  var ITEMS = __ITEMS__;
  var MAX_WAIT_MS = 9000;
  var STEP_MS = 600;
  var MAX_API = 1500000;
  var MAX_TEXT = 200000;
  var CHALLENGE = /captcha|are you a robot|access denied|pardon our interruption|queue-it|you are now in line|unusual traffic|verify you are human|request unsuccessful|incapsula/i;
  var started = Date.now();

  function post(msg) {
    try { BRIDGE.postMessage(JSON.stringify(msg)); } catch (e) { /* bridge unavailable */ }
  }
  function captured() {
    var cap = window.__cpwCaptured;
    return cap && Array.isArray(cap.products) ? cap.products : [];
  }
  function mentions(text) {
    for (var i = 0; i < ITEMS.length; i++) {
      if (new RegExp('(^|[^0-9])' + ITEMS[i] + '([^0-9]|$)').test(text)) { return true; }
    }
    return false;
  }
  function labeled(text) {
    for (var i = 0; i < ITEMS.length; i++) {
      if (new RegExp('item\\s*#?\\s*' + ITEMS[i] + '([^0-9]|$)', 'i').test(text)) { return true; }
    }
    return false;
  }
  function pageText() {
    try { return (document.body && document.body.innerText || '').slice(0, MAX_TEXT); } catch (e) { return ''; }
  }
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
  /* The category path: JSON-LD BreadcrumbList first, else the rendered breadcrumb (names only). */
  function breadcrumb() {
    var names = [];
    try {
      var nodes = document.querySelectorAll('script[type="application/ld+json"]');
      for (var i = 0; i < nodes.length && i < 10 && !names.length; i++) {
        var t = nodes[i].textContent || '';
        if (t.length > 200000 || t.indexOf('BreadcrumbList') < 0) { continue; }
        var j;
        try { j = JSON.parse(t); } catch (e) { continue; }
        var list = [].concat(j && j['@graph'] ? j['@graph'] : j).filter(function (o) { return o && o['@type'] === 'BreadcrumbList'; })[0];
        if (!list || !Array.isArray(list.itemListElement)) { continue; }
        names = list.itemListElement.slice().sort(function (a, b) { return (a.position || 0) - (b.position || 0); })
          .map(function (e) { return String((e && (e.name || (e.item && e.item.name))) || '').trim(); });
      }
      if (!names.length) {
        var els = document.querySelectorAll('nav[aria-label*="readcrumb"] li, ol.breadcrumb li, [class*="breadcrumb"] li, [data-testid*="readcrumb"] li');
        for (var k = 0; k < els.length && k < 12; k++) { names.push(String(els[k].innerText || els[k].textContent || '').trim()); }
      }
    } catch (e) { /* ignore */ }
    return names.filter(function (n) { return n && n.length < 60; }).slice(0, 8);
  }
  function heading(text) {
    if (!labeled(text)) { return ''; }
    try {
      var h = document.querySelector && document.querySelector('h1');
      return h ? String(h.innerText || h.textContent || '').trim().slice(0, 200) : '';
    } catch (e) { return ''; }
  }
  function isChallenge(text) {
    return /\/LogonForm/i.test(location.pathname) || CHALLENGE.test(document.title || '') || CHALLENGE.test(text.slice(0, 4000));
  }
  function apiTexts() {
    var out = [];
    var total = 0;
    captured().forEach(function (r) {
      if (!r || typeof r.text !== 'string' || !mentions(r.text)) { return; }
      if (total + r.text.length > MAX_API) { return; }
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
    var seen = challenge || api.length > 0 || ld.length > 0 || labeled(text);
    if (!seen && !final) { return false; }
    post({
      type: 'prices',
      items: ITEMS,
      url: location.href,
      title: document.title || '',
      challenge: challenge,
      apiTexts: api,
      pageText: text,
      jsonLd: ld,
      breadcrumb: challenge ? [] : breadcrumb(),
      heading: challenge ? '' : heading(text)
    });
    return true;
  }
  (function tick() {
    var done = Date.now() - started >= MAX_WAIT_MS;
    // Give the site a moment to render prices even after the item number appears.
    if (Date.now() - started >= 1800 && report(done)) { return; }
    if (done) { report(true); return; }
    setTimeout(tick, STEP_MS);
  })();
})();
