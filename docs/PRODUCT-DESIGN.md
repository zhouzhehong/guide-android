# Guide product and UX specification

## Visual direction

Guide uses a restrained Apple-inspired visual language: pure white surfaces, charcoal text, quiet greys, fine separators and generous whitespace. Avoid orange brand accents, warm template styling, neon gradients, heavy cards, decorative mascots and oversized icons. The conversation remains the visual focus.

The home screen follows the supplied ChatGPT mobile reference for its top toolbar, centered welcome state, composer and spacing. The bottom navigation is intentionally different: two actions only (Home and Settings), presented in a compact liquid-glass capsule using the Apache-2.0 Backdrop Compose library. Interaction details follow the three principles OPPO describes for ColorOS 17 Living Flow Design: Luminous Effect, Fluid Motion and Flexible Feedback. Pressable controls softly compress and spring back, with a low-contrast touch-origin glow; the glass navigation additionally follows drag position and settles onto the selected tab. The glass effect is isolated to the navigation surface; the rest of the UI remains calm and flat. The navigation ports the Apache-2.0 LiquidBottomTabs sample interaction from Kyant0/AndroidLiquidGlass: press-to-enlarge, pointer-following drag, cross-tab targeting and spring settling on release.

## ColorOS 17 interaction language

- Follow the documented Living Flow principles rather than reproducing proprietary system artwork: subtle translucent depth, continuity between states, and visible but restrained elastic touch feedback.
- Primary button and toolbar interactions use a short vertical compression, slight horizontal deformation and damped spring return. A very low-contrast touch-origin highlight communicates contact without washing out text or icons.
- The liquid navigation uses pointer-following drag, a movable glass lens, a traveling highlight and spring settling. Keep all feedback limited to interactive surfaces; do not add full-screen blur or persistent decorative glow.
- Reference: [ColorOS 17 official Living Flow Design overview](https://www.oppo.com/en/newsroom/stories/oppo-color-os-17-smooth/).

## System bars and safe areas

- Draw one white app canvas behind transparent system bars so status and navigation areas blend into the page without a colour seam.
- Keep content inside `WindowInsets.safeDrawing`, including status bars, display cutouts and navigation bars; do not hard-code system-bar heights.
- Use dark system-bar icons on the white surface and disable contrast scrims where supported.
- Apply IME insets separately so the composer stays above the keyboard without manually adding another status/navigation padding.

## Conversation and transparency

- Assistant answers are rendered as Markdown, not as unformatted raw strings.
- Normalize line endings and common heading/list markers before Markdown parsing. Do not alter fenced code, inline code, links, tables or math syntax through broad regex replacement.
- Use Android TextView-backed Markwon for Markdown rendering, with a small extension set for tables.
- The response's original source text remains intact for copy and re-rendering.
- Each assistant message has a compact thinking-status row. It is collapsed by default: "Thinking" while work is in progress and "Thought" when complete. Tapping expands a summary and the actual tool execution timeline; user-controlled expansion state is not reset by later progress events.
- Do not expose hidden internal chain-of-thought or raw model scratchpad. Show only concise, user-facing processing summaries and actual tool events emitted by the host.
- Tool events include a tool name, safe purpose summary, running/completed/failed state, short result summary and elapsed time. Never display raw secrets, tokens, passwords, or sensitive action payloads.

## Typography

Use PingFang SC Medium consistently for Chinese and Latin UI text, including Compose and Markdown rendering, with platform fallback for missing glyphs. The font is fetched at build time from a pinned upstream repository revision and verified against its Git blob SHA-1 before packaging. The upstream repository includes an MIT license, but its authority to sublicense Apple's PingFang font is not independently established; the third-party notice records this limitation. Confirm the applicable font rights before broad redistribution. Keep font weights and character subsets to the minimum required to limit APK and memory footprint.

## Performance and memory

- Avoid loading the MNN model in the accessibility process.
- Keep Compose state small and message/event models immutable.
- Share one application-scoped Markdown renderer instead of creating a parser/plugin instance per message.
- Keep tool event descriptions concise and never retain large tool payloads in chat state.
- Keep rich text rendering lazy with the conversation list; do not eagerly create TextViews for off-screen messages.
- Keep backdrop sampling limited to the 76dp underlay behind the bottom navigation; never record the full chat screen into a backdrop layer. Avoid full-screen blur or multiple continuously animated shader layers.
- Do not add large icon packs or unused liquid-glass demo code.
- Do not bundle model weights in the APK.
- Measure APK and installed-footprint changes separately from model data.

## App size strategy

- Start with ARM64 for the initial OPPO Find X6 Pro validation target.
- Enable R8 and resource shrinking for release builds.
- Use the selected PingFang SC Medium font consistently in Compose and Markwon; keep platform fallback for missing glyphs and avoid bundling unused font weights.
- Keep optional capabilities modular. Do not download and execute arbitrary native libraries as a shortcut; native runtime delivery must follow Android packaging rules.
- Measure compressed APK, installed application footprint, native runtime footprint and model data separately.

## Mandatory first-run sequence

1. Run device admission checks.
2. Show the accessibility purpose and privacy disclosure.
3. Hand off to Android Accessibility Settings; the user must manually enable Guide's service.
4. Re-check service state on return. Do not enter the chat UI until enabled.
5. If the user later disables the service, return to the setup gate.

Android does not allow an app to silently enable its own accessibility service. The user must explicitly enable the service in system Settings. The setup screen must explain that the service can read accessible content from other apps and perform limited UI actions, and can be disabled at any time.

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
