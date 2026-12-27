# Guide — development roadmap

## Product principles
- Premium, restrained UI inspired by the clarity of ChatGPT and Claude.
- Keep the base application lean; model weights are downloaded separately.
- Launch path: device admission → mandatory accessibility setup → assistant.
- Use Android native intents for app launches and system capabilities; use accessibility only for explicit in-app interaction.
- Read accessibility node content on demand, never continuously collect event text.
- Use an in-memory visual fallback only when useful node text is unavailable; do not persist screenshots.
- The user remains in control of permissions. Consequential actions require explicit confirmation.

## Phase 0 — project foundation
- [x] Android project structure and package ID
- [x] Chinese/English launcher-name resources
- [x] Compose chat interface and first-run welcome screen
- [x] GitHub Actions debug APK workflow
- [x] ARM64 baseline and R8/resource shrinking for Release
- [ ] First successful install and full device validation on OPPO Find X6 Pro

## Phase 1 — setup and permissions
- [x] First-run capability explanation screen
- [x] Mandatory accessibility setup gate after device admission
- [x] User-directed hand-off to Android Accessibility Settings
- [x] Re-check accessibility service state when Guide resumes
- [ ] Permission centre showing granted / not granted / Settings required
- [ ] Accessibility setup and vendor Settings navigation validation on OPPO ColorOS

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
- [x] Connect local text inference to the chat UI.
- [ ] Verify first model load, multi-turn quality and thermal behavior on OPPO Find X6 Pro.

## Phase 3 — local Qwen inference
- [x] Enable the MNN Omni build required for visual model inference.
- [x] Add an in-memory PNG → MNN image decoder → MultimodalPrompt bridge.
- [x] Clear temporary screenshot byte buffers and best-effort overwrite decoded image tensor.
- [ ] Verify actual screenshot understanding using the official Qwen3.5-4B-MNN visual assets on device.
- [ ] Measure vision latency and memory use on OPPO Find X6 Pro.
- [ ] Benchmark OpenCL vs CPU backend and select a stable default.
- [ ] Add token-by-token streaming.

## Phase 4 — phone assistant tools
- [x] Launch one or multiple installed apps through Android Launcher intents.
- [x] Set alarms and timers through Android AlarmClock intents.
- [x] Open supported Android Settings pages through system intents.
- [x] Read the active app accessibility node tree on explicit in-app tasks.
- [x] Execute limited node click, long-click, scroll and text-entry actions.
- [x] Add coordinate tap and swipe fallback for screens with no usable nodes.
- [ ] Validate app visibility resolution across OPPO/ColorOS and other Android launchers.
- [ ] Add broader system capability adapters (calendar, contacts, media and other APIs) only when their scopes and confirmations are implemented.
- [ ] Voice input and output
- [ ] Document import and basic TXT/Markdown/PDF operations
- [ ] Map search and navigation hand-off

## Phase 5 — reliability and release
- [x] Automatic APK-only preview GitHub Releases after successful CI builds.
- [ ] Conversation storage and user-controlled memory
- [ ] Model lifecycle and storage cleanup
- [ ] Release signing and versioned production GitHub Releases
- [ ] Review accessibility-service distribution policy before any app-store submission.
- [ ] Review icon, trademark and third-party asset rights before distribution

## Validation note
Items marked implemented are code-path implementations, not claims of verified end-to-end behavior. CI compilation, model download, MNN visual inference, gestures, ColorOS behavior and thermal performance must still be validated on physical hardware.
