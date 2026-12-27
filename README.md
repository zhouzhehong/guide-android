# 指南 Guide

A privacy-first Android AI assistant with local model support. The Chinese launcher name is **指南**; English devices display **Guide**.

## Product principles
- Chat-first interface with a restrained, modern visual language.
- Keep the APK lean; model weights are downloaded separately and are never bundled into the APK.
- Android 17 (API 37) or later; ARM64 first.
- First launch provides a capability setup flow. Android remains authoritative for permission grants and revocation.
- Consequential actions require explicit user confirmation.

## Current technical foundation
- Kotlin + Jetpack Compose.
- Alibaba MNN 3.6.2 source pinned as a Git submodule.
- ARM64 Android native runtime built in GitHub Actions.
- JNI bridge and Kotlin local inference adapter.
- Qwen3.5-4B-MNN package manager for private app storage, with resumable downloads and file integrity checks.
- Startup device-admission checks for Android/RAM tier and known local Root/injection indicators.

## Build and downloads
- Pushes to `main` build a Debug APK artifact for development testing.
- Version tags such as `v0.4.0` trigger the signed Release build and publish the APK plus SHA-256 checksum to GitHub Releases.
- Public downloads: https://github.com/zhouzhehong/guide-android/releases

The release workflow requires a stable signing keystore stored only in GitHub Actions Secrets. See [release publishing instructions](docs/RELEASE-PUBLISHING.md).

The model weights are separate from the APK. The runtime and download code still require device-level validation, especially model load, performance, thermal behavior and compatibility on the OPPO Find X6 Pro.

## Size strategy
- ARM64-only for the first target.
- R8 and resource shrinking enabled for Release builds.
- Model weights stored separately in app-private storage.
- CI reports APK size; installed app and model-data size must be measured independently on-device.

See [Product design](docs/PRODUCT-DESIGN.md), [Roadmap](docs/ROADMAP.md), [Security policy](docs/SECURITY.md) and [release publishing instructions](docs/RELEASE-PUBLISHING.md).
