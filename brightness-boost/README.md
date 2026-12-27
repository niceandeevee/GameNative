# Brighter

A small standalone Android app (Android 14+) that shows an app, or the whole phone, brighter than the
brightness slider allows. It is not part of the GameNative build.

## How it works

Android has no public way to raise the panel limit, but it does let HDR content go above normal
white. Brighter captures the screen and hands each frame straight back to the display compositor as
an extended-range layer with a declared brightness ratio, so the compositor does the brightening.
Nothing is redrawn or copied, which keeps lag and GPU use low. The ratio never exceeds what the
display reports (`Display.getHdrSdrRatio()`), so the panel's own brightness and heat limits still
apply. No root, and no network permission.

The layer is flagged to stay out of captures; otherwise it would capture itself and turn white. That
flag (`setSkipScreenshot`) is not in the public SDK, so it is reached through HiddenApiBypass. A
marker is checked at every start, and if the phone ignores the flag Brighter falls back to boosting
one app at a time.

The overlay is about 54% opaque. Android blocks touches through anything over 80%, and since newer
versions count the window and the picture inside it separately, two layers at 54% are the most that fit.

Starting a boost runs a short self-test that records how much HDR headroom the display gives at each
step, because some phones may turn HDR off while the screen is being captured.

## Modes

One app (the default) or the whole phone. On a Galaxy S24+ (SM-S926U1, Android 17) the display dropped
its HDR headroom to 1× the moment the whole screen was captured, so whole-phone mode does nothing
there. If the display gives no headroom, Brighter says so and stops.

## Limits

- Protected content (Netflix, banking apps) is captured as black, so it gets darker.
- The boosted picture is at least one frame behind the original, which can show in fast motion.
- The keyboard, notification shade and status bar sit above the overlay and are not boosted.
- There is little or no headroom left when the phone is already at sunlight brightness or hot.
- Boosting pauses when Android reports severe overheating.

## Build

`./gradlew assembleDebug testDebugUnitTest` → `app/build/outputs/apk/debug/app-debug.apk`
