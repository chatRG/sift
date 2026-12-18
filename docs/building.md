# Building Sift

Requirements: JDK 17+ and the Android SDK with platform 37.1 (`compileSdk`
37.1, API 37.1; `minSdk` 26, Android 8.0). The build uses Gradle 9.9.4 from
the wrapper, AGP 9.5.3 with its built-in Kotlin support, Kotlin 2.5.0 and
Compose BOM 2026.12.00. The Android Gradle plugin also needs SDK build-tools
36.0.0 or newer; Gradle installs it on first build if the SDK manager's
licences are accepted.

```bash
# from your clone of this repository
# point to your SDK if ANDROID_HOME is not set:
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew assembleDebug
```

Run checks the same way CI does:

```bash
./gradlew ktlintCheck lintDebug testDebugUnitTest
```

`./gradlew assembleRelease` produces a single universal APK under
`app/build/outputs/apk/release/` (Sift has no native code of its own -
the only `.so` files come from AndroidX's DataStore and graphics-path
helpers - so per-ABI splits would save about 45 KB and cost an extra
artifact to verify). Without signing environment variables (see
[release-signing.md](release-signing.md)) it is unsigned. Release APKs are
shrunk with R8 and resource shrinking but **not obfuscated**
(`-dontobfuscate` in `app/proguard-rules.pro`), keeping the shipped APK
auditable and the build reproducible.

Message cleanup's optional on-device AI suggestions use
`com.google.mlkit:genai-prompt:1.0.0`, resolved from Google's Maven repository
like any other dependency. The build needs no Google Play Services SDK and
works offline once dependencies are cached; at runtime the feature is offered
only on devices with AICore, and the app is fully functional without it. The
library's transitive AARs declare the `INTERNET` permission, which
`app/src/debug/AndroidManifest.xml` and `app/src/release/AndroidManifest.xml`
remove with `tools:node="remove"` - keep those overlays so merged manifests
stay offline.

> Follow-up: Gradle dependency verification / lockfiles are not yet
> configured; CI validates the Gradle wrapper checksum but does not yet pin
> dependency hashes.

The images in the README are captured from the debug build on an emulator by
the `Screenshots` workflow (`workflow_dispatch` → artifact `screenshots`);
`scripts/capture-screenshots.sh` drives the app with `adb` and
`scripts/ui_tap.py` and injects synthetic SMS through the emulator console.
