# MagCrop

An Android screenshot cropper with magnetic edges. Drag close to a boundary in the image and the crop snaps to it, then apply the same crop to many images at once.

Stage 1 (edge detection) is done, see the [validation record](docs/edge-detection.md). The Android UI has not been started. See the [requirements](docs/requirements.md).

## Development

Requires JDK 17 or later.

- `./gradlew :core:test`: runs the edge detection tests and accuracy statistics.
- `./gradlew :verify:run --args="samples/some-folder -v"`: checks the real screenshots in a folder and writes annotated images to `build/verify/`.

Sources and labels for the public screenshots are in `verify/public/`. `samples/` is never committed. To measure errors, put a `labels.csv` in the same folder with lines of `file name,v or h,position[,start,end]`.
