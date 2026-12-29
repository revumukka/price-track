# Changelog

Newest first. Each release also has `docs/release-notes-vX.Y.Z.md` for its GitHub release.

## 2.6.10

- Sam's Club item prices are read from the order page text, with a full-page receipt scan as a last resort.

## 2.6.9

- Receipt photo reading for Sam's Club now runs in the background, so the app stays smooth.

## 2.6.8

- When Sam's Club hides item prices, they're read from the receipt image on your phone.

## 2.6.7

- Insights counts a trip's total even while its item prices load.
- Sam's Club item prices are read from each order's page.

## 2.6.6

- Cleanup and polish, no feature changes.
- Store icons now default to the store app's own icon.

## 2.6.5

- Fixes Home getting stuck refreshing.
- Sam's Club items now save, with prices filled in from each order's details.
- Store icons from your phone: the free Cuscon icon pack, other icon packs, or store app icons.

## 2.6.4

- On-device AI (Gemini Nano) reads receipt items into clear names and categories, on your phone only.
- A Review list for unsure items, and each item shows where its category came from.
- Unsure items say Needs review instead of hiding in Other.

## 2.6.3

- Sam's Club trips now save, with your full purchase history by year.
- Fuel trips count as Gas, and returned items are marked.

## 2.6.2

- Every item you bought is looked up on Costco.com, so names and categories are right.
- Smarter reading of receipt shorthand like KSWTR40PK and KS ORG WH MK.
- Review Other: one tap to accept a suggested category, or accept all.

## 2.6.1

- Sam's Club import now starts reliably on samsclub.com, reads your purchase history pages, and only asks you to step in for a real human check.
- Clearer sign-in status for Sam's Club, a visible error if the import can't start, and richer Copy diagnostics.

## 2.6.0

- New Stores tab with status, Sync and Fix for each store. Settings is the gear.
- One simple Add a store flow: pick or scan, import receipts or just add a card.
- Sam's Club: import in-club and online purchases, and check Instant Savings on what you bought.

## 2.5.3

- Fixes coupon amounts like $450.00 off that should read $4.50 off.
- A deal never shows a final price of $0.00; it says Check amount instead.

## 2.5.2

- Receipt shorthand becomes real names, like Kirkland Signature Ultra Filtered Milk.
- Smarter categories, with a tap-through list of every item in each one.
- Coupon amounts with small cents, like $3.30, are read correctly.

## 2.5.1

- Costco history imports show receipts right away and never hang silently.
- Copy diagnostics now shows live import progress.

## 2.5.0

- Imports your whole Costco history, including gas and Costco.com orders.
- New Insights in History: spending, categories, top items and price changes.
- Long imports save as they go and continue next time.

## 2.4.2

- Updates show up within minutes and install by themselves when you leave the app.
- Settings shows the update status, with Install now, Retry and Copy update diagnostics.

## 2.4.1

- Swipe down to refresh on Home, Purchases, Deals, History, Savings and receipts.
- Home and Purchases also sync Costco receipts for members still signed in.

## 2.4.0

- Adjustments are grouped by warehouse, with a one-visit counter checklist.
- Costco.com orders get their own Claim online path.
- New Savings screen: totals, monthly chart, best claims and value per trip.
- A short note says what Price Track can't see.

## 2.3.5

- Costco.com prices now fill in on Deals by themselves.
- Claims you already got move to History more reliably, even for older receipts.
- If a refund receipt can't be read, the card asks "Possibly claimed?"

## 2.3.4

- Refund receipts are read again, so claimed adjustments move to History.
- The sync summary says when a refund receipt couldn't be read.

## 2.3.3

- Home shows when each member's Costco receipts were last synced, with Sync now.
- Claimed adjustments are found even without a refund label on the receipt.
- Every sync says what it found, including refunds and items moved to History.

## 2.3.2

- Get Costco.com prices fills in deals the coupon book doesn't price.
- Find on Costco.com on any deal, or add the shelf price yourself.
- Prices come from the page you see; Price Track never gets past Costco's checks.

## 2.3.1

- Every deal shows a price: the book's final price, what you paid, or a shelf price you add.
- Price adjustments you already claimed move to History on their own after a Costco sync.
- Already claimed? button on each card, and a quick review for unclear refunds.
- Costco sync is more reliable when Costco changes how receipts load.
- Shorter, clearer text in Settings.

## 2.3.0

- Updates inside the app. Price Track checks this project's GitHub Releases once a day, and when you open it if the last check was more than 12 hours ago. When a new version is out, you see a banner on Home and a notification. Tap either to read what's new, then tap Update now, Later, or Skip this version.
- Every update is verified before it installs. The download must match the checksum GitHub publishes for it, and it must be Price Track, newer than the version you have, and signed with the same key. Anything else is deleted and never installed.
- The first time you update this way, Android asks you once to allow Price Track to install apps. Turn on Allow from this source, come back, and the update continues. After that, Android only shows its usual install confirmation.
- Settings, About and updates shows your version and when Price Track last checked, with a Check for updates button and switches to turn automatic checks off or to download updates on Wi-Fi only.
- Update checks talk only to GitHub and send nothing about you. If Komi Store installs an update first, the banner simply goes away.
- Sharing an email to Price Track while it was already open could open an empty purchase screen. The shared email now opens in the window that received it.
- The member wizard keeps its title while you finish it, reads naturally when the member is you, and its status bar icons stay visible.
- Receipts from online orders no longer show a blank gap under the order barcode.

## 2.2.0

- Add members in a few taps. A short wizard asks who shops with this card (with quick picks like Me, Spouse or Partner), the membership number (type it or scan the barcode on the back of the card), which store it's for when the number doesn't tell, and, for Costco, whether to sign in now. It's the same in the first run, on Home and in Settings, Members.
- Show card. A bright, full-screen barcode of a member's membership number, with the number in large text, for the register. Swipe between members. Open it from the card icon on Home, Settings, Members, the Show my card shortcut on the launcher icon, or the Quick Settings tile. If a register can't scan it, use the store's official app or your physical card.
- Receipt barcodes. Each receipt shows its own barcode at the top (the Costco receipt barcode, or the order number for other stores). Tap it for a bright full-screen view at the returns desk.
- Returns are respected. Costco refund receipts in your sync mark the original purchase as returned, and so do return or refund emails and screenshots you share from any store. You can also mark an item as returned yourself, and undo it. Returned items get no suggestions, reminders or price checks, and a partial return counts only what you kept.
- Final prices on deals. Coupon cards that print a YOUR COST price now show "Final $Y" with the regular price and the amount off underneath. When the book doesn't print it but you bought the item, Price Track works it out from what you paid.
- Settings, Members shows a simple card per person with Show card, Edit, the Costco sign-in status and Remove, with undo. Card numbers are masked everywhere except the card screen.
- Plainer words throughout: members, cards and Costco sign-in.
- Export files gain the return details. Older export files still import.

## 2.1.0

- Sam's Club Instant Savings. The official book can't be read automatically, so you bring it in. In the Deals tab, tap the book icon, open the Instant Savings book, and take screenshots of its pages or copy the list. Share the screenshots or text to Price Track, or add them on that screen. Price Track reads the offers on your phone, including the amount off, item numbers, offers where item numbers vary, limits and dates, and shows them for review before saving. Your Sam's Club purchases are then matched against them like Costco coupons.
- Members for every store. Purchases from any store can be assigned to a household member, so you know whose card or account to bring when you claim. The Costco sign-ins you already have work as members.
- The home screen widget now shows a line per store when you have savings at more than one store.
- Target's holiday price match is set up for the 2027 season as well (bought November 1 to December 24, claim until December 24). Check Target's announcement in the fall, since stores can change these dates.

## 2.0.1

- Sharing a product link with a few words around it, such as "Check this out" followed by a Target link, now opens the link flow. Price Track recognizes the product, fills in today's price when the store's page allows it, and asks what you paid. Before, the surrounding words could show up as an item with a price of zero.
- Removed an old, unused screen from the Costco-only app.
- The README now points to the NOTICE file for the Costco Adjust credit.

## 2.0.0

- Costco: price adjustments within 30 days. Sign in to costco.com inside the app to import warehouse receipts (several accounts supported), and coupon books are read on your phone.
- Best Buy: price match within 15 days, or 60 days with My Best Buy Plus or Total (choose your membership in Settings). Add your own free Best Buy developer key in Settings to get prices from Best Buy's official Products API. Without a key, you check prices with one tap.
- Target: price match within 14 days, plus the holiday rule: items bought from November 1 to December 24 can be claimed until December 24.
- Home Depot: price match within 30 days.
- Sam's Club: no official policy, so the default is 14 days and marked as manager discretion. You can change the window in Settings.
- Walmart and Amazon: these stores do not adjust prices. Price Track reminds you that you can return the item and buy it again at the lower price, with the days left in the return window (Walmart 90 days, 30 for most electronics; Amazon about 30 days from delivery).
- Share an order confirmation email, a receipt PDF, a screenshot of an order, or a product link from any app to Price Track. Text in PDFs and screenshots is read on your phone. You review the store, items, prices, date and order number before anything is saved.
- Share a product link and enter what you paid. Price Track fills in today's price when the store's page allows it.
- Scan a barcode, or type a purchase in by hand.
- Purchases are never saved twice: the same order shared again only adds items it did not have yet.
- A background check makes one polite request per item now and then and identifies itself honestly. If a store blocks it, Price Track stops asking that store for a while and sends one Tap to check prices notification. Tap it to open the product page inside the app, and Price Track reads the price you see. It never tries to get around a store's checks.
- Every purchase counts down to the end of its window, with reminders 3 days and 1 day before it closes, even when no price could be checked.
- Foldable-first design: cover screen and inner screen layouts, tabletop and book postures, pop-up windows, keyboard shortcuts, the home screen widget, dark mode and accessibility.
- Export and import in Settings.
- Everything stays on your phone. There is no account, server, analytics or ads.
