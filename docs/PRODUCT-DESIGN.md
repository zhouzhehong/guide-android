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

## First-run permission setup
Guide uses a first-run explanation/setup screen. The preview build does not request permissions because the actual voice, notification-listener and accessibility features are not implemented yet. Once a feature ships, setup may batch normal runtime permission prompts where Android permits it.

| Capability | Android mechanism | Policy |
|---|---|---|
| Microphone | Runtime permission | Request only when voice input is implemented and user chooses to enable it. |
| Notifications | Runtime permission on supported versions | Request when the notification feature is implemented. |
| Location | Runtime permission | Request only for a location-dependent feature; explain approximate/precise choice. |
| Photos and documents | Photo Picker / Storage Access Framework | Prefer per-file selection; avoid broad storage access. |
| Accessibility service | User enables service in Android Accessibility Settings | Provide clear disclosure and a manual Settings hand-off; never silently enable. |
| Draw over other apps | Special app access | Request only if a floating assistant is implemented. |
| Notification listener | Notification access Settings | Request only if notification reading/reply is implemented. |
| Usage access | Usage access Settings | Request only if app-usage awareness is implemented. |
| Screen capture | MediaProjection consent | System consent is required for each capture session. |
| All-files access | Special app access | Avoid unless a narrowly scoped feature makes it essential. |

Android does not provide a single permission grant for every capability. Special access is user-controlled through Settings, and users can revoke permissions at any time. The app must continue to work in a reduced-capability mode when optional permissions are declined.

## Trust and consequential actions
Accessibility actions must be transparent, narrow and user-directed. Sending messages, posting, purchases, payments and account changes must pause for explicit user confirmation. Never imply that permissions can be made permanent or that users cannot revoke them.
