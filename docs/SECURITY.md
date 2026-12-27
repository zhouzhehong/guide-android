# Guide device admission and integrity policy

## Hard requirements
- Minimum Android platform: API 37 (Android 17).
- Minimum hardware tier: 12 GB decimal advertised RAM.
- Confirmed or strongly indicated Root, Root concealment framework, runtime hook, or untrusted boot state blocks startup.
- If Android's advertised RAM value cannot be read or does not meet the tier, startup is blocked.
- No Root compatibility mode or user override.

## Initial local checks
The first implementation checks selected Root-manager and hook-manager package IDs, common su/Magisk/KernelSU/APatch/module paths, build tags, selected verified-boot properties, process maps, mount table and kernel command line for known runtime markers.

The app uses targeted package visibility declarations instead of broad QUERY_ALL_PACKAGES access.

## RAM tier detection
RAM admission uses only ActivityManager.MemoryInfo.advertisedMem, the Android API representing the device's retail-advertised memory capacity. The threshold is 12_000_000_000 bytes (12 GB decimal). totalMem, /proc/meminfo, available memory and kernel release are diagnostic-only and must never substitute for advertisedMem in the admission decision. If advertisedMem is unavailable, startup fails closed because the required tier cannot be verified.

## Limitations and release requirement
Local checks are heuristic. A sufficiently privileged attacker can hide packages, files, properties and process markers. A normal application cannot guarantee detection of every Root concealment or compromised kernel. Before production release, add platform integrity verification (such as Play Integrity where supported) and define a fail-closed policy for devices without a supported attestation path. The app must not claim that local checks detect all Root modules.
