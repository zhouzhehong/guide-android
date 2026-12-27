# Building Guide

## GitHub Actions
A push to `main` starts the `Android APK` workflow. The workflow installs the Android 37.2 platform and Build Tools 37.0.0, builds `:app:assembleDebug`, and uploads `guide-debug-apk` as a workflow artifact.

## Local build
Use JDK 17, Gradle 9.6.0, Android SDK Platform 37 and Build Tools 37.0.0. Then run:

```bash
gradle --no-daemon :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The current environment used for initial repository authoring did not contain a downloadable Gradle distribution or Android SDK, so the first authoritative compilation result comes from GitHub Actions.

## Size checks
Compare the compressed APK size from CI with the installed application footprint on a test device. Model data must be measured separately because model weights are not part of the APK.
