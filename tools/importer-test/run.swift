// Runs the Costco receipts importer (and the document-start request capture) against mocked
// costco.com pages in JavaScriptCore, one fresh context per scenario.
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
exit(allPassed ? 0 : 1)
