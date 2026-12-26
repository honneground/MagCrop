# MagCrop

An Android image cropper with magnetic edges, tuned for screenshots. Drag close to a boundary in the image and the crop snaps to it, then apply the same crop to many images at once.

- Stage 1 (edge detection): works, but still below the accuracy targets in simulated drags, see the [validation record](docs/edge-detection.md).
- Stage 2 (single-image cropping, snapping and export): done, tested only on an emulator (Android 16).
- Stage 3 (batch cropping): done, also tested only on an emulator.
- Stage 4 (optional per-image snapping): not started.
- Advanced mode (slanted and perspective crops), a layout for large screens and a desktop version: not started.

The UI follows Material 3 Expressive, with colours from the wallpaper on Android 12 and later. The full plan is in the [requirements](docs/requirements.md).

## Known limitations

- The system photo picker does not reveal original file names, so results picked inside the app are named by capture time, for example `20261225_234800_crop.png`. Images shared to MagCrop from a gallery keep their names.
- Keep the app in the foreground during a batch. The system may interrupt it if it stays in the background too long.
- Formats Android cannot write directly, such as HEIC, are saved as PNG.

## Development

Requires JDK 17 or later and the Android SDK (platform 37.2, build tools 37.0.0). Set the SDK location with `sdk.dir` in `local.properties`.

- `./gradlew :app:assembleRelease`: builds `app/build/outputs/apk/release/app-release.apk`, signed with this machine's debug key.
- `./gradlew :core:jvmTest`: runs the edge detection tests and accuracy statistics.
- `./gradlew :app:connectedDebugAndroidTest`: tests batch cropping and magnetic dragging on a connected phone or emulator. It installs the debug build first and uninstalls MagCrop afterwards.
- `./gradlew :verify:run --args="samples/some-folder -v"`: checks the real screenshots in a folder and writes annotated images to `build/verify/`.

Sources and labels for the public screenshots are in `verify/public/`. `samples/` is never committed. To measure errors, put a `labels.csv` in the same folder with lines of `file name,v or h,position[,start,end]`.
