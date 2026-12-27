# Guide product and UX specification

## Visual direction
The UI should feel calm, precise and premium: warm neutral surfaces, charcoal typography, one restrained orange accent sampled from the chosen Schoolwork-inspired icon, thin dividers, generous whitespace, soft corners and subtle motion. Conversation content is the focus. Avoid anime/game aesthetics, neon gradients, dense dashboards, decorative mascots, excessive cards and oversized icons. Use ChatGPT/Claude as quality references for hierarchy and restraint, not as pixel-for-pixel copies.

## App size strategy
- Do not bundle model weights in the APK.
- Start with ARM64 for the initial OPPO Find X6 Pro validation target.
- Enable R8 and resource shrinking for release builds.
- Prefer vector drawables and system fonts; avoid large bundled fonts and duplicate density assets.
- Keep optional capabilities modular. Do not download and execute arbitrary native libraries as a shortcut; native runtime delivery must follow Android packaging rules.
- Measure compressed APK, installed application footprint, native runtime footprint and model data separately.

## Mandatory first-run sequence
1. Run device admission checks.
2. Show the accessibility purpose and privacy disclosure.
3. Hand off to Android Accessibility Settings; the user must manually enable Guide's service.
4. Re-check service state on return. Do not enter the chat UI until enabled.
5. If the user later disables the service, return to the setup gate.

Android does not allow an app to silently enable its own accessibility service. The user must explicitly enable it in system Settings. The setup screen must explain that the service can read accessible content from other apps and perform limited UI actions, and can be disabled at any time.

## Phone interaction routing
| User request | Preferred Android mechanism |
|---|---|
| Open one or multiple apps | Resolve launcher activities and use Android MAIN / LAUNCHER intents. Do not read screen nodes for app-only launches. |
| Set alarm or timer | Android AlarmClock SET_ALARM / SET_TIMER intents. |
| Open a system settings page | The matching public Android Settings intent, where available. |
| Operate a specific screen inside an app | Read AccessibilityNodeInfo only after an explicit user request; act through node actions. |
| Screen exposes no useful node text | Use accessibility screenshot as a visual fallback, only for that task. |

The model must not emit arbitrary shell commands, arbitrary intents or unvalidated package names. App names are resolved against launcher activities visible to the app. Multiple launches can be requested sequentially; Android controls task ordering and only one app normally remains foreground.

## Screenshot privacy and lifecycle
- Do not write screenshots to MediaStore, gallery, Downloads, app cache or a recycle bin.
- Capture only when the node tree contains no useful readable text for the requested task.
- Keep encoded screenshot data in memory only and pass it directly to the MNN multimodal API.
- Zero-fill temporary encoded byte arrays after inference, close the screenshot HardwareBuffer, recycle temporary Bitmaps and best-effort overwrite decoded image tensor memory before release.
- This is best-effort application-level cleanup, not a forensic guarantee that every OS, GPU or driver copy is physically erased.
- The first-run disclosure must tell users screenshot fallback exists; it must not be hidden from the permission explanation.

## Optional capabilities
| Capability | Android mechanism | Policy |
|---|---|---|
| Microphone | Runtime permission | Request only when voice input is implemented and the user chooses to enable it. |
| Notifications | Runtime permission on supported versions | Request when notification functionality is implemented. |
| Location | Runtime permission | Request only for a location-dependent feature; explain approximate/precise choice. |
| Photos and documents | Photo Picker / Storage Access Framework | Prefer per-file selection; avoid broad storage access. |
| Draw over other apps | Special app access | Request only if a floating assistant is implemented. |
| Notification listener | Notification access Settings | Request only if notification reading/reply is implemented. |
| Usage access | Usage access Settings | Request only if app-usage awareness is implemented. |
| MediaProjection | System capture consent | Not used for the primary screenshot fallback; AccessibilityService screenshot is preferred. |
| All-files access | Special app access | Avoid unless a narrowly scoped feature makes it essential. |

## Trust and consequential actions
Accessibility actions must be transparent, narrow and user-directed. Sending messages, posting, purchases, payments, transfers, deletion and account/security changes must pause for explicit user confirmation. The app should continue to work in a reduced-capability mode only where such mode does not bypass the required first-run accessibility gate.
