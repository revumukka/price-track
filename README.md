# Price Track (Android)

> Not affiliated with any retailer. Store names are used only to show where you shopped.

Price Track is a native Android app, built foldable-first for the Samsung Galaxy Z Fold (cover
screen and large inner screen), that watches what you bought at several stores and tells you
when you can get money back, how much, and how many days are left to claim it.

Many stores refund the difference when their own price drops soon after you buy (Costco 30 days,
Best Buy 15 or 60, Target 14, Home Depot 30). Others, like Walmart and Amazon, never adjust prices,
but you can still return the item and buy it again at the lower price inside the return window.
Price Track keeps every purchase on a countdown, checks prices politely, and explains how to claim
at each store.

It grew out of [Costco Price Watch](https://github.com/revumukka/costco-price-watch), which stays
available as a separate Costco-only app.

| Home on the cover screen | Dark mode | Inner screen (Fold) |
| --- | --- | --- |
| ![Home on the cover screen](docs/screenshots/adjustments-cover-light.png) | ![Dark mode](docs/screenshots/adjustments-cover-dark.png) | ![Inner screen](docs/screenshots/adjustments-inner-light.png) |

| Several stores | Stores in Settings |
| --- | --- |
| ![Multi-store home](docs/screenshots/multistore-compact.png) | ![Multi-store on the inner screen](docs/screenshots/multistore-expanded.png) |

| Share an order email | Tap to check a blocked price | Price drop found | How to claim |
| --- | --- | --- | --- |
| ![Shared email](docs/screenshots/pricetrack-share-email.png) | ![Tap to check](docs/screenshots/pricetrack-tap-to-check.png) | ![Price drop](docs/screenshots/pricetrack-home-drop.png) | ![How to claim](docs/screenshots/pricetrack-how-to-claim.png) |

The first rows are rendered on the JVM by Robolectric and Roborazzi from the real Compose UI
(`./gradlew :app:testDebugUnitTest -Proborazzi.record=true`); the last row is from an Android 16
emulator with synthetic data.

## Supported stores

| Store | What the store does | How purchases get in | How today's price is checked |
| --- | --- | --- | --- |
| Costco | Price adjustment within 30 days | Sign in to costco.com in the app (warehouse receipts, several member accounts), share, manual | Coupon books and weekly coupons, read on the phone |
| Best Buy | Price match within 15 days (60 with My Best Buy Plus or Total) | Share an order email or link, scan a barcode, manual | Best Buy's official Products API with your own free key; tap to check without one |
| Target | Price match within 14 days; holiday rule (bought Nov 1 to Dec 24, claim until Dec 24) | Share, scan, manual | One polite page check, tap to check if blocked |
| Home Depot | Price match within 30 days | Share, scan, manual | Tap to check (automatic checks are usually blocked) |
| Sam's Club | No official policy; club manager discretion (default 14 days, editable) | Share, scan, manual | Instant Savings book pages you share (screenshots or a pasted list), plus page checks and tap to check |
| Walmart | No price adjustments; return and rebuy within 90 days (30 for most electronics) | Share, scan, manual | One polite page check, tap to check if blocked |
| Amazon | No price adjustments; return and rebuy within about 30 days of delivery | Share, manual | Tap to check |

Policies change, so they ship as an editable table (`domain/src/main/resources/policies.json`)
with a "last checked" date and a link to each store's policy page. In Settings you can turn
stores on or off, pick a membership tier (Best Buy, Walmart electronics), or set your own window.
Every store card has a **How to claim** sheet with the store's instructions and exclusions.

## How purchases get in

1. **Share to Price Track** from Gmail, Samsung Email, a store app, Files or a browser: an order
   confirmation email (text or HTML), a receipt PDF (for example Gmail, Print, Save as PDF), a
   screenshot of an order, or a product link. Text in PDFs and screenshots is read on the phone with
   ML Kit text recognition. Price Track detects the store, the items, prices, quantities, the date and
   the order number, then shows a review screen before anything is saved.
2. **Product links**: share a link from a store app. Price Track recognizes the product id (SKU, TCIN,
   item id, ASIN...) and asks what you paid, prefilled with today's price when the page allows it.
3. **Barcode**: scan a UPC with the Google code scanner (no camera permission needed). With a Best Buy
   key, Best Buy products are looked up automatically.
4. **Manual entry** for anything else.
5. **Members**: assign any purchase to a household member (Settings, Members and Costco sign-ins), so
   you know whose card or account to use when you claim.
6. **Costco sync**: sign in to costco.com inside the app (you type your own credentials and complete
   any verification yourself; the password is never stored). Several member accounts are supported,
   each with its own isolated sign-in.

Purchases are de-duplicated by store, order number and product id, so sharing the same email twice
never creates duplicates.

## How prices are checked

- **Costco**: the current coupon book and weekly coupons are read from public Costco Insider pages
  with on-device text recognition, as in Costco Price Watch 1.0.2 (feed first, polite, cached).
- **Sam's Club Instant Savings**: the official book sits behind a bot challenge, so Price Track never
  fetches it. Open it from the Deals tab (book icon), take screenshots of the pages or copy the list,
  and share or paste them into Price Track. Offers, item numbers, "Item numbers vary" offers (matched
  by name), limits and dates are read on the phone, and you review them before saving.
- **Best Buy**: with your own free developer key (Settings, Price checks; how-to at
  developer.bestbuy.com), prices come from Best Buy's official Products API by SKU or UPC. Data
  provided by Best Buy. Requests are spaced out and cached briefly.
- **Other stores**: a background job makes one polite request per item now and then, identifying
  itself honestly as `PriceTrack/<version>`, and reads the schema.org price on the page. If a store
  answers with a block (403, 429, a challenge page) or no price, Price Track stops asking that store
  for a while (honoring Retry-After) and sends one grouped **Tap to check prices** notification. Tap
  it to open the product page inside the app; you see the page as usual and Price Track reads the
  price shown. It never tries to get around a block or solve a challenge.
- Every purchase gets a countdown and reminders 3 days and 1 day before its window closes, even when
  no price could be checked.

Savings are the price paid minus the current price, per unit, times the quantity, only while the
store's window is open. For return-and-rebuy stores the card says "Rebuy saves $X" and how many days
are left in the return window.

## Install

### With Komi Store (recommended)

[Komi Store](https://komistore.app) installs and updates apps straight from GitHub releases. Search
**price-track** in Komi Store, or open or share this repository's link
(`https://github.com/revumukka/price-track`) with Komi Store, then tap **Install**.

### The APK

1. On the phone, open the project's **GitHub Releases** page and download `price-track-<version>.apk`.
2. Open the downloaded file. Android asks you to allow installs from your browser or My Files: tap
   **Settings**, turn on **Allow from this source**, then go back.
3. Tap **Install**, then **Open**.

Price Track installs next to Costco Price Watch (it has its own app id). To bring your Costco data
over, update Costco Price Watch to 1.2.0, tap Settings, **Export data for Price Track**, then in Price
Track tap Settings, **Import data**.

## Large screens and foldables

Price Track keeps the foldable quality bar of Costco Price Watch: no orientation lock, bottom bar on
the cover screen, navigation rail and list-detail layouts on the inner screen, a permanent drawer on
very wide windows, tabletop and book posture support, state kept across fold, unfold, rotation and
resizing, usable down to a 320 x 400 dp pop-up window, keyboard shortcuts (Ctrl+R, Ctrl+F, Ctrl+N,
Ctrl+O, Ctrl+1 to Ctrl+5), mouse and stylus support, drag and drop of receipts JSON, edge-to-edge
insets, and a resizable home-screen widget.

## Privacy

- Everything you save stays **only on your phone** in a local database. There is no account,
  server, analytics or ads. Cloud and device-transfer backup are disabled for app data.
- Shared emails, PDFs and screenshots are read on the device and never uploaded.
- Network access: costco.com (when you sync Costco receipts), public Costco Insider pages (coupon
  books), Best Buy's API (only with your key), and the product pages of items you bought (one polite
  request now and then, or when you open them yourself). All traffic is HTTPS.
- Export and import use files you pick; nothing is sent anywhere.

## Build from source

Requirements: JDK 17, Android SDK with `platforms;android-37.2` and `build-tools;37.0.0`.

```bash
./gradlew :domain:test :app:testDebugUnitTest   # unit and Robolectric tests
./gradlew ktlintCheck :app:lintDebug            # code style and Android Lint
./gradlew :app:assembleRelease                  # signed, minified release APK
swift tools/importer-test/run.swift             # macOS: Costco importer script against a mocked costco.com
```

Release builds read signing details from a properties file outside the repository
(`~/.android/costco-adjust-keystore.properties`, or the path in `COSTCO_ADJUST_KEYSTORE_PROPERTIES`)
and fall back to the debug key when it is missing. Never commit keystores or passwords.

| Module | What it contains |
| --- | --- |
| `domain/` | Pure Kotlin, JVM-tested: store policies and claim windows, purchase text and link parsers, price extraction, Best Buy API parsing, Costco receipt and coupon parsing, the matcher, export format. |
| `app/` | Android app: Compose UI (MVVM), Hilt, Room, DataStore, WorkManager, ML Kit text recognition and code scanner, WebView sign-in and tap to check, Glance widget. |

## Known limitations

- Store policies are summarized and can change; check the store's policy page before you go.
- Most store sites block automated price checks; those stores rely on tap to check.
- Email layouts vary. The review screen lets you fix anything the parser missed.
- Sam's Club Instant Savings need you to bring in the pages (screenshots or a list); they are not
  fetched automatically.
- Walmart electronics use the 30-day return window only if you pick that tier for the store.

## License

MIT License, see [LICENSE](LICENSE). Parts of the parsing and matching logic are adapted from
[Costco Adjust](https://github.com/rmcf1/costco-adjust) (MIT); see [NOTICE](NOTICE) for the credit.

Not affiliated with any retailer. Costco, Best Buy, Target, The Home Depot, Sam's Club, Walmart and
Amazon are trademarks of their respective owners, used here only to describe compatibility.
