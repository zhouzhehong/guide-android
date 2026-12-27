# 指南 Guide

A privacy-first Android AI assistant with on-device model support. The Chinese launcher name is **指南**; English devices display **Guide**.

## Product principles
- Premium, restrained, chat-first interface inspired by the clarity of ChatGPT and Claude.
- Keep the installable application lean; model weights are downloaded separately and are never bundled in the APK.
- First launch provides a capability setup wizard. It requests only permissions needed for shipped features and guides special permissions through Android Settings.
- Android remains authoritative: users can revoke permissions at any time, and screen capture requires fresh consent for each session.
- Consequential actions such as sending messages, posting, purchasing or payments require explicit user confirmation.

## Project identity
- App name: 指南 / Guide
- Application ID: `app.guide.assistant`
- Repository: `guide-android`
- Initial device validation: OPPO Find X6 Pro (ARM64)

## Build
The GitHub Actions workflow builds a debug APK on pushes to `main` and on manual dispatch. The current starter is a project/UI foundation; MNN runtime integration, an actual Qwen model catalogue, resumable downloads and phone automation are planned phases, not yet completed.

## Size strategy
- ARM64-only for the first target device.
- R8 code shrinking and resource shrinking for Release builds.
- Vector artwork and system fonts; avoid duplicate assets and unnecessary dependencies.
- Model weights stay in app-private storage outside the APK.
- CI reports APK size; installed app and model-data size must be measured separately on device.

See [Product design](docs/PRODUCT-DESIGN.md) and [Roadmap](docs/ROADMAP.md).