// Runs the Costco receipts importer (and the document-start request capture) against mocked
// costco.com pages in JavaScriptCore, one fresh context per scenario; then the same for Sam's Club.
// Usage (macOS): swift tools/importer-test/run.swift
// IMPORTER_DEBUG=<scenario> also prints every non-receipt message that scenario posted to the app.
import Foundation
import JavaScriptCore

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
let assets = root.appendingPathComponent("../../app/src/main/assets")
let harness = try String(contentsOf: root.appendingPathComponent("harness.js"), encoding: .utf8)
let importerTemplate = try String(contentsOf: assets.appendingPathComponent("costco_receipts.js"), encoding: .utf8)
let capture = try String(contentsOf: assets.appendingPathComponent("costco_capture.js"), encoding: .utf8)

// (scenario, attempt, install capture script, follow a navigate request with attempt 2 like the app does)
let scenarios: [(String, Int, Bool, Bool)] = [
  ("legacy", 1, true, false),
  ("member", 1, true, false),
  ("msal", 1, true, false),
  ("captured", 1, true, false),
  ("navigate", 1, true, false),
  ("attempt2", 2, true, false),
  ("cookie", 2, true, false),
  ("signedout", 1, true, false),
  ("gateway400-passive", 1, true, true),
  ("gateway400-replay", 1, true, true),
  ("replay-daterange-iso", 1, true, true),
  ("replay-us-unpadded", 1, true, true),
  ("friend-no-azure", 1, true, true),
  ("refunds", 1, true, false),
  ("detail400-refund", 1, true, false),
  ("ui-detail", 1, true, true),
  ("full-history", 1, true, false),
  ("full-history-reject", 1, true, false),
  ("online-orders", 1, true, false),
  ("prune-full", 1, true, false),
]

var importMode = "incremental"
var importKnown = "[]"
func importer(_ attempt: Int) -> String {
  importerTemplate
    .replacingOccurrences(of: "__LOOKBACK_MONTHS__", with: "6")
    .replacingOccurrences(of: "__ATTEMPT__", with: String(attempt))
    .replacingOccurrences(of: "__MODE__", with: importMode)
    .replacingOccurrences(of: "__SINCE__", with: "")
    .replacingOccurrences(of: "__KNOWN__", with: importKnown)
}

var allPassed = true
for (name, attempt, installCapture, follow) in scenarios {
  let ctx = JSContext()!
  var failed = false
  ctx.exceptionHandler = { _, value in
    print("JS exception in \(name): \(value?.toString() ?? "?")")
    failed = true
  }
  func drain() { for _ in 0..<200 { ctx.evaluateScript("void 0") } }
  ctx.evaluateScript("var SCENARIO = '\(name)';")
  ctx.evaluateScript(harness)
  // A scenario may ask for a full-history import or pass receipts already saved.
  importMode = ctx.evaluateScript("typeof IMPORT_MODE === 'string' ? IMPORT_MODE : 'incremental'")?.toString() ?? "incremental"
  importKnown = ctx.evaluateScript("typeof IMPORT_KNOWN !== 'undefined' ? JSON.stringify(IMPORT_KNOWN) : '[]'")?.toString() ?? "[]"
  if installCapture { ctx.evaluateScript(capture) }
  ctx.evaluateScript("preImport();")
  ctx.evaluateScript(importer(attempt))
  drain()
  if follow {
    let navigated = ctx.evaluateScript("messages.some(function (m) { return m.type === 'navigate'; })")?.toBool() ?? false
    if navigated {
      // The app loads the Orders page (same document for a hash route), then injects attempt 2.
      ctx.evaluateScript("onNavigate();")
      drain()
      ctx.evaluateScript(importer(2))
      drain()
    }
  }
  if ProcessInfo.processInfo.environment["IMPORTER_DEBUG"] == name {
    // Everything the importer sent to the app except receipt bodies (what "Copy diagnostics" would see).
    print(ctx.evaluateScript("JSON.stringify(messages.filter(function (m) { return m.type !== 'receipts'; }), null, 1)")?.toString() ?? "")
  }
  let result = ctx.evaluateScript("results()")?.toString() ?? "no result"
  print(result)
  if failed || !result.hasPrefix("PASS") { allPassed = false }
}
// "Get prices from Costco.com": capture + the price reader on mocked search/product pages.
let pricesHarness = try String(contentsOf: root.appendingPathComponent("prices_harness.js"), encoding: .utf8)
let pricesTemplate = try String(contentsOf: assets.appendingPathComponent("costco_prices.js"), encoding: .utf8)
for name in ["prices-api", "prices-page", "prices-challenge", "prices-notfound", "prices-warehouse", "prices-product"] {
  let ctx = JSContext()!
  var failed = false
  ctx.exceptionHandler = { _, value in
    print("JS exception in \(name): \(value?.toString() ?? "?")")
    failed = true
  }
  func drain() { for _ in 0..<200 { ctx.evaluateScript("void 0") } }
  ctx.evaluateScript("var SCENARIO = '\(name)';")
  ctx.evaluateScript(pricesHarness)
  ctx.evaluateScript(capture)
  ctx.evaluateScript("sitePage();")
  drain()
  ctx.evaluateScript(pricesTemplate.replacingOccurrences(of: "__ITEMS__", with: "[\"1896208\"]"))
  drain()
  let result = ctx.evaluateScript("results()")?.toString() ?? "no result"
  print(result)
  if failed || !result.hasPrefix("PASS") { allPassed = false }
}
// Sam's Club: the capture + purchase history importer on mocked samsclub.com pages.
let samsHarness = try String(contentsOf: root.appendingPathComponent("sams_harness.js"), encoding: .utf8)
let samsCapture = try String(contentsOf: assets.appendingPathComponent("sams_capture.js"), encoding: .utf8)
let samsTemplate = try String(contentsOf: assets.appendingPathComponent("sams_receipts.js"), encoding: .utf8)
for name in ["sams-passive", "sams-replay", "sams-dom", "sams-challenge", "sams-challenge-start", "sams-signedout", "sams-spa", "sams-hidden-px", "sams-script-error", "sams-filter-error", "sams-detail-nav", "sams-pending-incremental", "sams-detail-modules", "sams-receipt-image", "sams-page-text"] {
  let ctx = JSContext()!
  var failed = false
  ctx.exceptionHandler = { _, value in
    print("JS exception in \(name): \(value?.toString() ?? "?")")
    failed = true
  }
  func drain() { for _ in 0..<400 { ctx.evaluateScript("void 0") } }
  ctx.evaluateScript("var SCENARIO = '\(name)';")
  ctx.evaluateScript(samsHarness)
  let mode = ctx.evaluateScript("IMPORT_MODE")?.toString() ?? "incremental"
  let known = ctx.evaluateScript("JSON.stringify(IMPORT_KNOWN)")?.toString() ?? "[]"
  func importer(_ attempt: Int) -> String {
    samsTemplate
      .replacingOccurrences(of: "__ATTEMPT__", with: String(attempt))
      .replacingOccurrences(of: "__MODE__", with: mode)
      .replacingOccurrences(of: "__SINCE__", with: "")
      .replacingOccurrences(of: "__KNOWN__", with: known)
      .replacingOccurrences(of: "__STATE__", with: ctx.evaluateScript("JSON.stringify((messages.filter(function (m) { return m.type === 'state'; }).pop() || { data: IMPORT_STATE }).data || {})")?.toString() ?? "{}")
  }
  ctx.evaluateScript(samsCapture)
  ctx.evaluateScript("preImport();")
  ctx.evaluateScript(importer(1))
  drain()
  // Like the app: a client-side route event runs the importer again on the new page; otherwise a
  // navigate request loads that page, then the importer runs again.
  var attempt = 1
  var routesSeen = 0
  func count(_ type: String) -> Int { Int(ctx.evaluateScript("messages.filter(function (m) { return m.type === '\(type)'; }).length")?.toInt32() ?? 0) }
  while attempt < 12 && count("navigate") >= attempt {
    attempt += 1
    if count("route") > routesSeen {
      routesSeen = count("route")
    } else {
      ctx.evaluateScript("onNavigate();")
      drain()
    }
    ctx.evaluateScript(importer(attempt))
    drain()
  }
  if ProcessInfo.processInfo.environment["IMPORTER_DEBUG"] == name {
    print(ctx.evaluateScript("JSON.stringify(messages.filter(function (m) { return m.type !== 'receipts'; }), null, 1)")?.toString() ?? "")
  }
  let result = ctx.evaluateScript("results()")?.toString() ?? "no result"
  print(result)
  if failed || !result.hasPrefix("PASS") { allPassed = false }
}
for name in ["sams-prices-badge", "sams-prices-challenge"] {
  let ctx = JSContext()!
  var failed = false
  ctx.exceptionHandler = { _, value in
    print("JS exception in \(name): \(value?.toString() ?? "?")")
    failed = true
  }
  func drain() { for _ in 0..<200 { ctx.evaluateScript("void 0") } }
  ctx.evaluateScript("var SCENARIO = '\(name)';")
  ctx.evaluateScript(samsHarness)
  ctx.evaluateScript(samsCapture)
  ctx.evaluateScript("pricesPage();")
  drain()
  let prices = try String(contentsOf: assets.appendingPathComponent("sams_prices.js"), encoding: .utf8)
  ctx.evaluateScript(prices.replacingOccurrences(of: "__ITEMS__", with: "[\"980500001\"]"))
  drain()
  let result = ctx.evaluateScript("pricesResults()")?.toString() ?? "no result"
  print(result)
  if failed || !result.hasPrefix("PASS") { allPassed = false }
}
exit(allPassed ? 0 : 1)
