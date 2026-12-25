# MagCrop

An Android screenshot cropper with magnetic edges. Drag close to a boundary in the image and the crop snaps to it, then apply the same crop to many images at once.

- Stage 1 (edge detection): done, see the [validation record](docs/edge-detection.md).
- Stage 2 (single-image cropping, snapping and export): done, tested only on an emulator (Android 16).
- Stage 3 (batch cropping): not started.

The full plan is in the [requirements](docs/requirements.md).

## Known limitations

- The system photo picker does not reveal original file names, so results picked inside the app are named by capture time, for example `20261225_234800_crop.png`. Images shared to MagCrop from a gallery keep their names.
- Formats Android cannot write directly, such as HEIC, are saved as PNG.

## Development

Requires JDK 17 or later and the Android SDK (platform 37.2, build tools 37.0.0). Set the SDK location with `sdk.dir` in `local.properties`.

- `./gradlew :app:assembleRelease`: builds `app/build/outputs/apk/release/app-release.apk`, signed with this machine's debug key.
- `./gradlew :core:test`: runs the edge detection tests and accuracy statistics.
- `./gradlew :verify:run --args="samples/some-folder -v"`: checks the real screenshots in a folder and writes annotated images to `build/verify/`.

Sources and labels for the public screenshots are in `verify/public/`. `samples/` is never committed. To measure errors, put a `labels.csv` in the same folder with lines of `file name,v or h,position[,start,end]`.
