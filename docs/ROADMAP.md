# 指南 Guide — development roadmap

## Product principles
- Premium, restrained UI inspired by the clarity of ChatGPT and Claude.
- Keep the base application lean; model weights are downloaded separately.
- First-run setup explains capabilities and requests permissions only when relevant features exist.
- The user remains in control of all permissions.
- Consequential actions require explicit confirmation.

## Phase 0 — project foundation
- [x] Android project structure and package ID
- [x] Chinese/English launcher-name resources
- [x] Compose chat interface and first-run welcome screen
- [x] GitHub Actions debug APK workflow
- [x] ARM64 baseline and R8/resource shrinking for Release
- [ ] First successful CI build and install on OPPO Find X6 Pro

## Phase 1 — setup and permissions
- [x] First-run capability explanation screen
- [ ] Actual permission flows added only alongside shipped features
- [ ] Permission centre showing granted / not granted / Settings required
- [ ] Accessibility disclosure and user-directed Settings flow

## Phase 2 — local Qwen model package
- [x] ModelScope repository file-list discovery for Qwen3.5-4B-MNN.
- [x] App-private model package directory (not bundled in APK).
- [x] Per-file resumable HTTP Range downloads.
- [x] Repository SHA-256 verification when metadata supplies a SHA-256.
- [x] Required language/vision files and the LLM graph metadata file presence checks.
- [ ] Run a real full-download and checksum verification on Find X6 Pro.
- [ ] Verify the model's exact tokenizer and auxiliary-file requirements on-device.
- [x] Pin official MNN 3.6.2 source and build its Android ARM64 runtime in CI.
- [x] Add JNI bridge and Kotlin AssistantEngine adapter.
- [x] Replace the fake preview reply path with local MNN generation once the model is installed.
- [ ] Verify first model load, multi-turn quality and thermal behavior on OPPO Find X6 Pro.

## Phase 3 — local Qwen inference
- [ ] Verify current MNN-LLM Android runtime and supported model formats
- [ ] Select a compatible small Qwen model for device testing
- [ ] Model catalogue, resumable download and SHA-256 verification
- [ ] Offline inference connected to the chat UI
- [ ] Measure RAM, cold start, token throughput, thermal behavior and install size

## Phase 4 — phone assistant tools
- [ ] App launching and system settings intents
- [ ] User-approved accessibility actions
- [ ] Voice input and output
- [ ] Document import and basic TXT/Markdown/PDF operations
- [ ] Map search and navigation hand-off

## Phase 5 — reliability and release
- [ ] Conversation storage and user-controlled memory
- [ ] Model lifecycle and storage cleanup
- [ ] Release signing and versioned GitHub Releases
- [ ] Review icon, trademark and third-party asset rights before distribution
