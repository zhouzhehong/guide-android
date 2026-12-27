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

## Phase 2 — local Qwen inference
- [ ] Verify current MNN-LLM Android runtime and supported model formats
- [ ] Select a compatible small Qwen model for device testing
- [ ] Model catalogue, resumable download and SHA-256 verification
- [ ] Offline inference connected to the chat UI
- [ ] Measure RAM, cold start, token throughput, thermal behavior and install size

## Phase 3 — phone assistant tools
- [ ] App launching and system settings intents
- [ ] User-approved accessibility actions
- [ ] Voice input and output
- [ ] Document import and basic TXT/Markdown/PDF operations
- [ ] Map search and navigation hand-off

## Phase 4 — reliability and release
- [ ] Conversation storage and user-controlled memory
- [ ] Model lifecycle and storage cleanup
- [ ] Release signing and versioned GitHub Releases
- [ ] Review icon, trademark and third-party asset rights before distribution
