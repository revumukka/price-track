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

| Stores tab | Add a store | Before you sign in | Several stores |
| --- | --- | --- | --- |
| ![Stores tab](docs/screenshots/stores-compact.png) | ![Pick a store](docs/screenshots/add-store-pick-compact.png) | ![Trust step](docs/screenshots/add-store-trust-compact.png) | ![Multi-store home](docs/screenshots/multistore-compact.png) |

| Share an order email | Tap to check a blocked price | Price drop found | How to claim |
| --- | --- | --- | --- |
| ![Shared email](docs/screenshots/pricetrack-share-email.png) | ![Tap to check](docs/screenshots/pricetrack-tap-to-check.png) | ![Price drop](docs/screenshots/pricetrack-home-drop.png) | ![How to claim](docs/screenshots/pricetrack-how-to-claim.png) |

| Add a member | Show card at the register | Deals with final prices | Receipt barcode | Update inside the app |
| --- | --- | --- | --- | --- |
| ![Member wizard](docs/screenshots/pricetrack-wizard-compact-1.png) | ![Show card](docs/screenshots/pricetrack-card-emulator.png) | ![Final prices](docs/screenshots/pricetrack-deals-real.png) | ![Receipt barcode](docs/screenshots/pricetrack-receipt-barcode.png) | ![Update sheet](docs/screenshots/pricetrack-update-sheet.png) |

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
| Sam's Club | No official policy; club manager discretion (default 14 days, editable) | Sign in to samsclub.com in the app (in-club and online purchase history, new in 2.6.0), share, scan, manual | Instant Savings checked on samsclub.com for what you bought, Instant Savings book pages you share, tap to check |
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
5. **Stores tab**: every store you added, with a status (Connected, Syncing, Needs sign-in, Needs you,
   Card only, Site changed), receipts and last sync, and **Show card**, **Sync** and **Fix**. **Add a
   store** is one flow everywhere: pick the store (or scan a card; the app guesses the store and asks
   you to confirm), choose **Import receipts** or **Card only**, read what is read and that your
   password stays on the phone, sign in on the store's website, review the trips found, done. People
   are optional ("Whose card?"), so one person can have Costco and Sam's Club. **Fix** reopens the
   same store sign-in and never adds a duplicate. Settings is the gear on Stores and Home.
6. **Costco and Sam's Club sync**: sign in to costco.com or samsclub.com inside the app (you type your
   own credentials and complete any verification yourself; the password is never stored). Each store
   account has its own isolated sign-in. Sam's Club reads the in-club and online purchase history the
   site shows you; if it asks you to prove you're human, the store shows **Needs you** until you
   finish it. Sam's adjustments are up to the club, so suggestions say "May be eligible, ask Member
   Services".
7. **Full Costco history**: a member's first sync reads every receipt Costco keeps (in 92-day steps,
   about 3 years back at most), including gas station receipts and Costco.com orders. Later syncs only
   read from the last receipt minus 35 days. Long imports save as they go: tap **Stop, continue
   later** or close the app, and the next sync picks up where it stopped. The Stores tab shows
   "312 receipts" and the store menu has **Re-import full history**.

Purchases are de-duplicated by store, order number and product id, so sharing the same email twice
never creates duplicates.

## Returns

Price Track never suggests a price adjustment for something you took back:

- **Costco**: refund receipts and returned lines in your synced receipts mark the original purchase as
  returned (same member when known, same item number, the earliest purchase still at home before the
  return date, quantity by quantity). A partial return counts only the units you kept.
- **Return emails and screenshots**: share a return or refund confirmation from any store. Price Track
  matches it to the purchase by order number and item; if it can't, it asks you to pick the item.
- **By hand**: Mark as returned (or Undo return) on any item in Receipts or on a Home card.

Returned items get no suggestions, reminders or price checks, disappear from Home and the widget, and
show a Returned badge in the purchase.

## Claimed price adjustments

Claimed a price adjustment at the counter? Sync your Costco receipts: the refund shows up there, and
Price Track moves the item to History ("Detected automatically"). A refund equal to what you paid is
a return; a smaller one that matches the saving is a price adjustment; anything unclear asks you.
Price adjustment emails from other stores work the same way when shared. Each card also has an
**Already claimed?** button. Home shows when each member's receipts were last synced; when that's over a day ago, cards
offer **Sync to check** first, and after a sync they say "Not claimed as of today".

If Costco won't return a refund receipt's lines, Price Track opens that receipt on the Orders page so
the site loads it. If it still can't be read, cards bought before that refund ask **Possibly claimed?**
(**Yes, claimed** or **Not yet**) and stay out of the total until you answer. Receipts saved earlier
without lines get them on the next sync; each refund line is applied only once.

## Savings

Tap the total in History (or Savings in the rail on wide screens) to see what you recovered all time and
this year, a 12 month chart, best claims, value per trip and totals by store and member.

## Insights

History > Insights shows what you spend, worked out on the phone from your receipts (returns taken out): totals, trips and
average basket; spend by member, warehouse, online vs warehouse and category; gas on its own (gallons, price per gallon);
top and most frequent items, price changes, buying rhythm and a 12 month trend. Filter by member, store and period, tap an
item for its history and deals, long press to change its category (it sticks to the item number), and export a CSV.
Receipt shorthand is decoded on the phone ("KS ULF MLK" reads Kirkland Signature Ultra Filtered Milk, in Dairy & Eggs), with
the receipt text kept underneath. Tap a category (or its donut slice) to see every item and purchase in it, search and sort
them, and long press to select items and move them to another category.

## Categories with on-device AI

On phones with Gemini Nano (Android AICore), Price Track asks the on-device model to read each
receipt item into a plain name, a category and a short subcategory. It uses the receipt text, the
store, the department, the Costco.com name and category when known, coupon titles and your own
past choices. Answers are checked: the category must be one of the app's categories, and a name may
only use words found in the inputs, so nothing is invented. Nothing leaves the phone. Order of trust:
your choice, the store website's own category, the on-device AI when sure, departments learned from
your items, then the built-in shorthand rules. Anything still unsure shows as **Needs review**, and
**Review** offers one-tap fixes. If the model isn't on the phone yet, Insights asks once whether to
download it. Copy the categorization report from Insights to see the source mix and a 30-item
on-device self-test.

## Swipe down to refresh

Pull down on Home, Purchases, Deals, History, Savings or a receipt. Home and Purchases also sync Costco
receipts for members still signed in, in a hidden page while the app is open (at most every 10 minutes
unless you pull again). An expired sign-in asks you to sign in; a Costco check stops it. The toolbar
refresh button and Ctrl+R do the same.

## Cards and barcodes

- **One visit per warehouse**: Adjustments are grouped by warehouse ("S Indianapolis #1227: 3 items,
  $18.00"). **Counter checklist** lists the member cards and receipt barcodes to bring, each item with
  paid vs now, and the total to ask for. Costco.com orders get **Claim online** (form or chat) instead.
- **What Price Track can't see**: manager markdowns (.97), apparel sizes and colors, and some bulky or
  delivered items.
- **Show card**: a bright, full-screen Code 128 barcode of a member's membership number with the
  number in large text, for the register. Swipe between members. Open it from the card icon on Home,
  the Stores tab, the launcher shortcut **Show my card**, or the Quick Settings tile. The screen goes
  to full brightness while it's shown. If a register can't scan it, use the store's official app or
  your physical card. Numbers are shown masked (last 4 digits) everywhere else.
- **Receipt barcode**: each receipt shows its own barcode on top (the Costco receipt barcode, or the
  order number for other stores). Tap it for the bright full-screen view at the returns desk.

Barcodes are drawn on the phone with ZXing; nothing is sent anywhere.

## How prices are checked

- **Costco**: the current coupon book and weekly coupons are read from public Costco Insider pages
  with on-device text recognition, as in Costco Price Watch 1.0.2 (feed first, polite, cached). When a
  coupon shows its "YOUR COST" price, the Deals tab shows the final price after the discount ("Final
  $29.99, Reg $34.99, $5 off"). Otherwise it uses a shelf price you add (tap **Add price**) or what you
  paid for that item. Pages read before 2.3.1 are read again once so older deals get their prices.
  The book prints cents small and raised ("SAVE $3³⁰"); Price Track reads the glyph sizes so that is
  $3.30, not $330. When only the digits are known it picks the plausible amount (a known price, or
  big-ticket words like TV or mattress) and marks unclear ones **Check amount** with the scan one tap away.
- **Product names and categories**: receipt shorthand is decoded on the phone ("KS ULF MLK" becomes
  Kirkland Signature Ultra Filtered Milk). In the same hidden page as Costco.com prices, Price Track
  also reads the product's name and Costco's category for your most-bought items (about 20 per visit,
  kept for good), and learns a receipt department's category once enough of your items in it agree.
- **Costco.com prices**: automatic while the app is open. When Costco deals have no price (or their
  price is a week old), Price Track opens costco.com search in a hidden page of its own browser (the
  site's own pages and scripts, the same session as your Costco sign-in) and reads the price the site
  shows for that exact item number: at most 10 items per visit, 2.5 seconds apart, each checked at most
  weekly (not found too). It never runs in the background and never calls Costco's APIs itself. When the
  site's own product data has a warehouse price, it shows "Warehouse $Z" instead of "Costco.com $Z". If
  Costco shows a check, queue or sign-in, it stops and pauses for a day; Deals shows "Costco.com prices
  paused. Tap to continue" to continue in a visible page. **Refresh Costco.com prices** (Deals menu)
  retries items still without a price.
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

### Updates inside the app

Price Track checks this repository's GitHub Releases each time you open it (if the last check is over
15 minutes old), when you pull to refresh Home or Settings, and every 6 hours in the background.
With **Install updates automatically** (on by default, any network unless you pick Wi-Fi only) it
downloads the new APK to its private storage and installs it only after checking the published SHA-256,
that it is Price Track, newer, and signed with the same key. It never interrupts you: while the app is
open you see "Update ready" with **Restart**; otherwise it installs when you leave the app. After the
first in-app update, Android 12+ installs later ones without a prompt; before that (or when Komi Store
or a browser installed the app) a notification "Price Track x is ready. Tap to install" opens Android's
confirmation. Settings, About and updates shows the status and has **Copy update diagnostics**. Price
Track doesn't take update ownership, so Komi Store can keep updating it too; if Komi installs first,
the banner simply disappears.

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
- Update checks contact only GitHub (`api.github.com` and GitHub's release download servers). No
  data about you or your purchases is sent; the request carries only the app's name and version.
- Export and import use files you pick; nothing is sent anywhere. The export includes your members'
  card numbers (your own data), so keep the file somewhere private.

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
- Sam's Club import and Instant Savings checks are new in 2.6.0 and learn the site's format on the
  first real run; use **Copy diagnostics** on the Sam's Club screen if something is missing. Pull to
  refresh does not sync Sam's Club yet; tap **Sync** on the Stores tab.
- Sign-in import is Costco and Sam's Club only for now; other stores are cards only ("Coming soon").
- **Show card** draws a Code 128 barcode, whatever format the card was scanned in.
- Walmart electronics use the 30-day return window only if you pick that tier for the store.
- Store detection from a membership number is a best guess (Costco and Sam's Club number shapes);
  pick the store if it's wrong. Some registers may not accept a phone barcode.

## License

MIT License, see [LICENSE](LICENSE). Parts of the parsing and matching logic are adapted from
[Costco Adjust](https://github.com/rmcf1/costco-adjust) (MIT); see [NOTICE](NOTICE) for the credit.

Not affiliated with any retailer. Costco, Best Buy, Target, The Home Depot, Sam's Club, Walmart and
Amazon are trademarks of their respective owners, used here only to describe compatibility.
