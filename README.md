# ShopNotes

An Android app for taking timestamped notes and photos during mystery shops. It is meant to be used alongside Timestamp Camera. Home-screen widgets let you add a note or a photo to the active shop, each with its exact time, without opening the app. The app has a button to add each one to your home screen.

## Features

- **Quick note widget:** a small pop-up with one-tap buttons (Entered, Greeted, Ordered Food, Food Arrived…) and a text box. Each note is saved with the exact time under the active shop. Buttons you've used drop off as the visit goes on, the next step comes first, and arrival buttons (Drinks Arrived, Food Arrived) appear only once something is on order. Buttons for things that can happen more than once (Server, Ordered Drink, Table visit…) stay. Right after saving, Undo removes the note. The **Quick buttons** button on a shop's screen opens the same pop-up without the widget.
- **Shop Photo widget:** a one-tap button that takes a photo for the active shop and stamps it with the date, time, GPS coordinates and street address — the same proof-of-visit stamp the shops require. It is a camera: it is labelled "Shop Photo" with a camera icon, takes one photo per deliberate tap, and never records audio, bursts, or captures on a timer or in the background. Each photo is saved twice, named `ShopPhoto_<date>_<time>.jpg`: a copy in the shop inside the app, and a full-size copy in your Gallery (DCIM/Camera) for uploading to report sites.
- **Timings:** measures waits such as greeting, drinks, food and check, including a separate time for each food item (snacks, sides, main, salad, sandwich or a typed item).
- **Timestamp Camera photos:** photos named `TimePhoto_...` that were taken during a shop appear in that shop's timeline.
- **Private by design:** optional fingerprint/PIN lock (on by default; Android does the check, and the app never sees your fingerprint or PIN), screenshots and the recent-apps preview are blocked, and the app has no internet permission, so your notes and photos stay on your phone. Shop photos are kept in the app's private storage; the only copies outside it are Shop Photo's Gallery copies and the Timestamp Camera photos you took yourself. Addresses are the one exception: to find a street address for a Shop Photo stamp, or to place a shop, home or lodging address on the map for Mileage, Android's built-in geocoder sends that address or location to Google. Open in Maps sends the day's addresses to Google Maps when you tap it. Your notes, photos and mileage log never leave the phone unless you export or share them.
- **Guidelines:** paste a shop's guidelines page into the shop (or select the text in your browser and Share → Notes). The app reads it on the phone, with no internet and no AI, and suggests the shop's details (fee, date, address), a checklist to tick off, the form's yes/no questions to watch for, report due time, and quick buttons and timing rules with targets (for example "drinks within 5 minutes"). You review and edit everything before it's saved.
  - **During the shop:** the Quick note pop-up shows waits against their targets ("Entree: 9m of 14m", red once over) and the checklist to tick. Some buttons tick the checklist for you ("Ordered Dessert" ticks "Must order a dessert"). Food Arrived offers the items the shop requires you to order. Server/Bartender notes can include height and how you learned the name (name tag, introduced, on check, overheard).
  - **Wait alerts:** when a wait with a target runs out ("Food: 14m target passed"), or a minimum time is reached ("Total visit: 45m minimum reached"), the phone buzzes twice: no sound, and the lock screen shows only "Reminder". Tapping it opens the Quick note pop-up. The alert is made on the phone, with no internet. It can come a minute or so late if the phone has been idle.
  - **Before you go:** Complete shop lists anything still unticked and how many required photos you have.
  - Tested with guideline pages from two shopping companies; others use the same general rules.
- **Report:** each shop has a Report button that lays the notes out for report forms (time in/out, timings, staff descriptions, then the timeline with minutes into the visit), ready to copy or share. With guidelines, it also lists the form's yes/no questions in the form's order, with the measured time next to each timing question. Tap Yes / No / N/A on each question in the shop and the Report shows your answer; an unanswered timing question with a target shows what the timing says.
- **Mileage:** give each shop a visit date and address (filled in from its guidelines when they have them). Mileage puts the shops on the same day into the shortest round trip from home and logs each drive. Drives between shops count as business miles; trips to and from home don't, unless you set a distance beyond which they do, or you're away overnight and start from your lodging. Miles are estimated on the phone (straight line × 1.25) with no internet; Open in Maps shows the real route in Google Maps, and you can type the real miles over any estimate. The log is kept separately from shops, so it stays after a shop is deleted (you can still remove any day from it), is included in backups, and can be shared as text for taxes.
- **Deleting a shop** removes its notes, the app's copies of its photos, and the Gallery copies of its Shop Photo pictures. Timestamp Camera's own photos (`TimePhoto_...`) are never deleted, so you can keep using Timestamp Camera for anything else.
- **Automatic cleanup:** a shop is deleted this way 90 days after it was first marked complete. Reopening a shop doesn't reset the timer.
- **Export and backup:** share a shop as text with its photos, or back everything up to a password-encrypted file (AES-256-GCM, key from PBKDF2-SHA256). Without the password a backup can't be restored. Older unencrypted backups can still be restored.

## Requirements

- Android 11 (API 30) or newer
- Timestamp Camera (optional, for camera photos)

## Building

You need JDK 17 and the Android SDK.

```
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. You can also run the **ShopNotes Android build** workflow from the Actions tab, which posts the APK on the `shopnotes-test` release.

## Acceptable use

ShopNotes is for recording your own mystery shop visits. It takes a photo only when you tap the widget, and it is presented plainly as a camera — it is not a hidden or covert camera and must not be used as one. Only take and keep photos your shop guidelines allow, follow local laws on photography and recording (many places require everyone's consent to record audio; this app records none), and don't use it to photograph or track anyone without their knowledge.

## License

MIT. See [LICENSE](LICENSE).
