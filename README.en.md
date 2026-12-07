# CamHeic — auto-convert vivo camera photos to HEIC

> An LSPosed module: photos **newly taken** by the vivo camera are automatically converted to
> HEIC (HEVC), keeping full EXIF metadata; the original JPEG is removed after a successful
> conversion. Existing photos are never touched.

## Features

- Only processes photos taken after the module is enabled (tracked via MediaStore `DATE_ADDED`)
- Waits for the file write to finish (`IS_PENDING` + size stability), so no truncated JPEG is read
- Validates the HEIC before replacing anything; on failure the original photo is kept
- **Full EXIF preservation**: manufacturer, model, capture time, ISO, aperture, exposure, focal
  length, flash, white balance, GPS, vendor UserComment, etc.
- MediaStore fields (date taken, GPS, orientation) are carried over
- Live photos (JPG + MP4 pairs) are skipped to protect the motion data
- Single background worker, hardware HEVC encoding, roughly 1–2 s per photo

## How it works

Based on analysis of the camera and media framework code structure, the module:

1. Keeps a worker thread inside the camera process polling MediaStore for new camera JPEGs
2. Decodes the JPEG → `BitmapFactory`, encodes with `MediaCodec` (`video/hevc`, hardware encoder)
3. Writes a standard HEIC container using an in-module HEIF muxer:
   - `ftyp` (heic / mif1)
   - `meta`: `hdlr`, `pitm`, `iinf`, `iloc`, `iprp` (`hvcC`, `ispe`, `colr`), `iref/cdsc`
   - `mdat`: primary HEVC image + `Exif` item
4. Extracts EXIF (TIFF structure) from the original JPEG's APP1 segment and stores it as a HEIF
   `Exif` item
5. Inserts a MediaStore HEIC entry, writes the data, then deletes the original JPEG entry/file

## Requirements

- Target app: vivo camera (`com.android.camera`)
- Android 10+ (`minSdkVersion 29`), LSPosed required
- Module package: `com.dsh.camheic`, legacy Xposed API

## Build

Dependencies:

- JDK 8+ (`javac`, `keytool`)
- Android SDK build-tools (with `lib/d8.jar` and `apksigner`)
- `aapt`
- `android.jar` (platform API 29+)

```bash
ANDROID_JAR=/path/to/android.jar \
BUILD_TOOLS=/path/to/build-tools \
./build.sh
# output: build/camheic.apk
```

## Install

1. Install `camheic.apk`
2. Enable “CamHeic” in LSPosed Manager and scope it to **Camera** (`com.android.camera`)
3. Force-stop the camera and open it again (the module loads with the camera process)

## Verify

```bash
adb logcat -s CamHeic
```

After taking a photo:

```
jpeg 6199869B -> bitmap 3072x4096
exif 42444B
heif items=2 exif=42444
converted IMG_XXXXXXXX_XXXXXX.jpg -> IMG_XXXXXXXX_XXXXXX.heic (1601043B, del=1)
```

## Limitations

- Conversion requires the camera process to be alive; if you leave the camera immediately, the
  photo is converted the next time the camera opens
- Live photos are not converted yet (kept as JPG + MP4 pairs)
- Conversions queue up during burst shooting (about 1–2 s each)

## Disclaimer

This project is for personal learning and technical research only. It is experimental and
provides no guarantee of any result.

Modifying the camera capture flow may cause conversion failures or metadata issues; use at your
own risk. Disable the module and restart the camera to restore the original behavior. This project
is not affiliated with vivo and does not contain or distribute any vendor proprietary code or
resources.

## License

GNU General Public License v3.0 (GPL-3.0), see [LICENSE](LICENSE).
