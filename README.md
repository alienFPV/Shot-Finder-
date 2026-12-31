# RetroShot 6.1

New: a proper handwriting font (Caveat) for captions, replacing the system cursive style.

New: clothesline gallery, captions editable in the gallery, filters folded behind one button.

New: in-app gallery, custom filter, random light leaks and scratches, Polaroid caption.

New: photo booth (4 shots in one strip), volume buttons as the shutter, countdown beeps.

New: Sepia, Fade, Cinema and Neon looks, rounded or Polaroid frame, double exposure, import from gallery, share, remembered settings.

Formerly ShotFinder 2. Shot suggestions are gone; the Retro look always adds the date.

Installs next to the old ShotFinder (new application id). New: six colour looks with strength, 3 s / 10 s timer, thirds and golden grid, retro date stamp, redesigned controls.

An Android camera app that finds a good shot in whatever it sees and guides you to it with a frame and zoom. Everything is computed on the phone, with no internet connection needed.

Requires Android 10 or newer. The frame follows the scene thanks to the gyroscope.

## How to use
1. Point the rear camera at a scene and hold still for a moment, or tap **✦ Find shot**.
2. Follow the arrow until the dot is inside the ring in the center. Zoom adjusts itself.
3. The frame turns green and the phone vibrates: take the photo.

**Next shot** shows another proposal, **Auto** turns automatic searching on and off, **Objects** shows detected objects.

**☀ Manual** shows a brightness slider. **Retro: on** adds a film-style look with a strength slider (the preview shows an approximation). Every photo also gets a copy with a rounded frame, saved next to the original.

## How it works
- `framing/ShotComposer.kt`: composition rules (rule of thirds, horizon, main subject, calm edges) pick the candidates.
- `analysis/AestheticModel.kt`: a NIMA network scores up to 24 shots and decides between them.
- `framing/ViewGeometry.kt`: turns a shot into a direction in space and into movement hints.

The frame tracks phone rotation, not walking. With nearby objects, search again after you change position.

## Getting the APK (GitHub, nothing to install)
1. Every push runs the **APK** workflow (Actions tab).
2. When it turns green, download `ShotFinder.apk` from Releases and install it on the phone.

## Android Studio
Open this folder → Sync → Run (phone with USB debugging enabled).

Note: each APK built on GitHub has a new debug key, so uninstall the old version before installing a newer one.

## Model
`app/src/main/assets/aesthetic.tflite` was built from the MobileNet weights of [idealo/image-quality-assessment](https://github.com/idealo/image-quality-assessment) (Copyright 2018 idealo internet GmbH, Apache License 2.0). Changes: converted to TensorFlow Lite (float16); the output is the mean score instead of the score distribution. License text: `LICENSE-idealo.txt`.
