# MagCrop

An image cropper for Android and desktop with magnetic edges, tuned for screenshots. Drag close to a boundary in the image and the crop snaps to it, then apply the same crop to many images at once.

- **Magnetic edges**: by default, edges stop only at boundaries detected in the image. Two softer levels allow every position.
- **Loupe**: shows the middle of the edge you drag, or the part at your finger.
- **Tap to select**: a tap selects the card, picture or list row around it, and tapping again steps outwards.
- **Batches**: decide on the first image and all others reuse its crop. "Snap each" looks up the edges again in every image instead, and lists unclear ones for review.
- **Perspective**: crop tilted or skewed content, such as a photographed page. Corners snap to slanted lines and the result is straightened into a rectangle.
- **Saved crops**: keep frequently used crops and apply them to other images of the same size.
- **Phones, tablets and desktop**: controls move beside the image in wide windows.

## Download

The [latest release](https://github.com/honneground/MagCrop/releases/latest) has an APK for Android 10 or later and a portable version for Windows.

## Status

Everything above works, but the Android app has only been tested on an emulator (Android 16) and the desktop version only on Windows 11. Snapping is still below some of its accuracy targets, see the [validation record](docs/edge-detection.md).

The UI follows Material 3 Expressive, with colours from the wallpaper on Android 12 and later. The full plan is in the [requirements](docs/requirements.md).

## Desktop

Open images with the button, by dropping files or folders onto the window, or by passing them as arguments. Results go to `MagCrop` in the pictures folder.

| Input | Action |
|---|---|
| Mouse wheel | Zoom |
| Arrow keys | Move the selected edge by 1 pixel, or by 10 with Shift |
| Ctrl+Z | Undo |
| Ctrl+O | Choose images |
| Esc | Back |

## Known limitations

- "Snap each" works with upright crops only, not in perspective mode.
- The system photo picker does not reveal original file names, so results picked inside the app are named by capture time, for example `20261225_234800_crop.png`. Images shared to MagCrop from a gallery keep their names.
- Keep the app in the foreground during a batch. The system may interrupt it if it stays in the background too long.
- Formats that cannot be written directly, such as HEIC on Android and GIF or BMP on desktop, are saved as PNG. The desktop version cannot open HEIC.

## Development

Requires JDK 17 or later and the Android SDK (platform 37.2, build tools 37.0.0). Set the SDK location with `sdk.dir` in `local.properties`.

- `./gradlew :app:assembleRelease`: builds `app/build/outputs/apk/release/app-release.apk`, signed with this machine's debug key.
- `./gradlew :desktop:run`: starts the desktop version.
- `./gradlew :desktop:createDistributable`: builds a portable folder with its own Java runtime in `desktop/build/compose/binaries/main/app/`. Needs a JDK that includes `jpackage`.
- `./gradlew :desktop:test`: tests the desktop version without opening a window.
- `./gradlew :core:jvmTest`: runs the edge detection tests and accuracy statistics.
- `./gradlew :app:connectedDebugAndroidTest`: tests cropping, batches and magnetic dragging on a connected phone or emulator. It installs the debug build first and uninstalls MagCrop afterwards.
- `./gradlew :verify:run --args="samples/some-folder -v"`: checks the real screenshots in a folder and writes annotated images to `build/verify/`.

The code is split into `core` (edge detection and crop calculations), `ui` (screens and state shared by all platforms), `app` (Android), `desktop`, and `verify` (accuracy measurements).

Sources and labels for the public screenshots are in `verify/public/`. `samples/` is never committed. To measure errors, put a `labels.csv` in the same folder with lines of `file name,v or h,position[,start,end]`.
