# ShopNotes

An Android app for taking timestamped notes during mystery shops. It is meant to be used alongside Timestamp Camera. A home-screen widget lets you add a note to the active shop, with its exact time, without opening the app.

## Features

- **Quick note widget:** a small pop-up with one-tap buttons (Entered, Greeted, Ordered Food, Food Arrived…) and a text box. Each note is saved with the exact time under the active shop.
- **Timings:** measures waits such as greeting, drinks, food and check, including a separate time for each food item (snacks, sides, main, salad, sandwich or a typed item).
- **Timestamp Camera photos:** photos named `TimePhoto_...` that were taken during a shop appear in that shop's timeline.
- **Private by design:** fingerprint/PIN lock, screenshots and the recent-apps preview are blocked, and the app has no internet permission. Your notes stay on your phone.
- **No camera or location access:** ShopNotes never takes photos or tracks where you are. It only reads Timestamp Camera photos you have already taken.
- **Export and backup:** share a shop as text with its photos, or back everything up to a zip file.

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

ShopNotes is for recording your own mystery shop visits. Only take and keep photos your shop guidelines allow, follow local laws on photography and recording, and don't use it to track or watch anyone.

## License

MIT. See [LICENSE](LICENSE).
