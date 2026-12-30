# MagCrop

An image cropper for Android, desktop and the web with magnetic edges, tuned for screenshots. Drag close to a boundary in the image and the crop snaps to it, then apply the same crop to many images at once.

- **Magnetic edges**: clear boundaries in the image attract the edges, and every position in between can be reached. A strong level stops only at boundaries.
- **Loupe**: shows the middle of the edge you drag, the part at your finger, or the place where the boundary is. What gets cut off is darker.
- **The view follows**: when you let go, it moves to the new crop, unless you have zoomed in yourself.
- **Tap to select**: a tap selects the card, picture or list row around it, and tapping again steps outwards.
- **Batches**: decide on the first image and all others reuse its crop. "Snap each" looks up the edges again in every image instead, and lists unclear ones for review.
- **Perspective**: crop tilted or skewed content, such as a photographed page. Tap it to select it, or drag the sides, and the corners too if you turn that on. They snap to slanted lines. The result is straightened into a rectangle, even if a part of the content lies outside the photo.
  MagCrop grew out of the perspective correction experiments in
  [Between the Lines](https://github.com/honneground/between-the-lines).
  It brings the detection of surface boundaries and the reconstruction of
  missing edges into a tap-to-crop workflow for photographs.
- **Saved crops**: keep frequently used crops and apply them to other images of the same size.
- **Settings**: light and dark themes, main colours, how snapping and the loupe behave, and the folder for results.
- **Phones, tablets and desktop**: controls move beside the image in wide windows.

## Download

The [web version](https://honneground.github.io/MagCrop/) runs in the browser without installing anything.

The [latest release](https://github.com/honneground/MagCrop/releases/latest) has an APK for Android 10 or later and a portable version for Windows. Both can update themselves from the settings, and go online for nothing else.

## Status

Everything above works, but the Android app has only been tested on an emulator (Android 16), the desktop version only on Windows 11, and the web version only in Chromium browsers. Snapping does not find every boundary yet.

The UI follows Material 3 Expressive, by default with colours from the wallpaper on Android 12 and later.

## Desktop

Open images with the button, by dropping files or folders onto the window, or by passing them as arguments. Results go to `MagCrop` in the pictures folder, unless you choose another folder in the settings.

| Input | Action |
|---|---|
| Mouse wheel | Zoom |
| Arrow keys | Move the selected edge by 1 pixel, or by 10 with Shift |
| Ctrl+Z | Undo |
| Ctrl+O | Choose images |
| Esc | Back |

## Web

Open images with the button, by dropping them onto the page, or by pasting them. The keyboard shortcuts are the same as on desktop, except Ctrl+O. Images are processed on your device and never uploaded.

A single result is downloaded right away, and a batch as one ZIP archive. The browser decides where downloads go. After the first visit the page also works offline, and the browser can install it as an app.

## Known limitations

- If the chosen folder for results is gone, saving fails with a message. Nothing is saved elsewhere without telling you.
- "Snap each" works with upright crops only, not in perspective mode.
- The system photo picker does not reveal original file names, so results picked inside the app are named by capture time, for example `20261225_234800_crop.png`. Images shared to MagCrop from a gallery keep their names.
- Keep the app in the foreground during a batch. The system may interrupt it if it stays in the background too long.
- Formats that cannot be written directly, such as HEIC on Android and WebP, GIF or BMP on desktop and the web, are saved as PNG. The desktop and web versions cannot open HEIC.
- The web version keeps all images in memory, so very large batches may need the Android or desktop version.

## Development

Requires JDK 17 or later and the Android SDK (platform 37.2, build tools 37.0.0). Set the SDK location with `sdk.dir` in `local.properties`.

- `./gradlew :app:assembleRelease`: builds `app/build/outputs/apk/release/app-release.apk`, signed with the release key described in `~/.magcrop/signing.properties`. Without that file, the package is `app-release-unsigned.apk`.
- `./gradlew :desktop:run`: starts the desktop version.
- `./gradlew :desktop:createDistributable`: builds a portable folder with its own Java runtime in `desktop/build/compose/binaries/main/app/`. Needs a JDK that includes `jpackage`.
- `./gradlew :desktop:test`: tests the desktop version without opening a window.
- `./gradlew :web:site`: builds the web version in `web/build/site/`. Any static web server can host it. Pushing to `main` publishes it to GitHub Pages.
- `./gradlew :core:jvmTest`: runs the edge detection tests and accuracy statistics.
- `./gradlew :app:connectedDebugAndroidTest`: tests cropping, batches and magnetic dragging on a connected phone or emulator. It installs the debug build first and uninstalls MagCrop afterwards.
- `./gradlew :verify:run --args="samples/some-folder -v"`: checks the real screenshots in a folder and writes annotated images to `build/verify/`.

Before publishing a release, put its packages into one folder and run `java scripts/SignRelease.java that-folder`. The apps only accept updates that are in the signed list, so `SHA256SUMS.txt` and `SHA256SUMS.txt.sig` have to be published too. The packages have to be named like `MagCrop-1.2.3.apk` and `MagCrop-1.2.3-windows-x64.zip`.

The code is split into `core` (edge detection and crop calculations), `ui` (screens and state shared by all platforms), `app` (Android), `desktop`, `web`, and `verify` (accuracy measurements).

Sources and labels for the public screenshots are in `verify/public/`. `samples/` is never committed. To measure errors, put a `labels.csv` in the same folder with lines of `file name,v or h,position[,start,end]`.

## License

Copyright (C) 2026 honneground. MagCrop is free software under the [GNU General Public License, version 3](LICENSE).

Most icons are [Material Icons](https://github.com/google/material-design-icons) by Google, under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
