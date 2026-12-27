# Guide device admission and integrity policy

## Hard requirements
- Minimum Android platform: API 37 (Android 17).
- Minimum hardware tier: 12 GB RAM.
- Confirmed or strongly indicated Root, Root concealment framework, runtime hook, or untrusted boot state blocks startup.
- If RAM cannot be read or does not meet the supported tier, startup is blocked.
- No Root compatibility mode or user override.

## Initial local checks
The first implementation checks advertised or kernel-visible physical memory, selected Root-manager and hook-manager package IDs, common su/Magisk/KernelSU/APatch/module paths, build tags, selected verified-boot properties, process maps, mount table and kernel command line for known runtime markers.

The app uses targeted package visibility declarations instead of broad QUERY_ALL_PACKAGES access.

## RAM tier detection
The app first checks Android's ActivityManager.MemoryInfo.advertisedMem, which represents the retail advertised physical-memory capacity. If the OEM does not provide it, the app falls back to Android 17's documented 12 GB MemTotal tier floor of 9216 MiB. This avoids treating memory reserved by firmware and hardware as a reduction in the advertised RAM tier. The target OPPO Find X6 Pro still requires real-device verification.

## Limitations and release requirement
Local checks are heuristic. A sufficiently privileged attacker can hide packages, files, properties and process markers. A normal application cannot guarantee detection of every Root concealment or compromised kernel. Before production release, add platform integrity verification (such as Play Integrity where supported) and define a fail-closed policy for devices without a supported attestation path. The app must not claim that local checks detect all Root modules.
