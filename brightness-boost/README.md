# Brighter

A small standalone Android app (Android 14+) that shows another app brighter than the brightness
slider allows. It is not part of the GameNative build.

## How it works

Android has no public way to raise the panel limit, but it does let HDR content go above normal
white. Brighter captures one app, multiplies its brightness and redraws it in an HDR window on top.
The multiplier never exceeds the headroom the display reports (`Display.getHdrSdrRatio()`), so the
panel's own brightness and heat limits still apply. No root, and no network permission.

The overlay is 80% opaque because Android blocks touches through anything more opaque.

## Limits

- Only the chosen app is boosted, and only while it is full screen.
- Protected content (Netflix, banking apps) is captured as black, so it gets darker.
- The boosted picture trails the original slightly, which can show as faint ghosting in motion.
- There is little or no headroom left when the phone is already at sunlight brightness or hot.
- Boosting pauses when Android reports severe overheating.

## Build

`./gradlew assembleDebug testDebugUnitTest` → `app/build/outputs/apk/debug/app-debug.apk`
