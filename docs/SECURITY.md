# Guide device admission and integrity policy

## Hard requirements
- Minimum Android platform: API 37 (Android 17).
- Minimum hardware tier: 12 GB RAM.
- Confirmed or strongly indicated Root, Root concealment framework, runtime hook, or untrusted boot state blocks startup.
- If RAM cannot be read or does not meet the supported tier, startup is blocked.
- No Root compatibility mode or user override.

## Initial local checks
The first implementation checks total memory reported by ActivityManager, selected Root-manager and hook-manager package IDs, common su/Magisk/KernelSU/APatch/module paths, build tags, selected verified-boot properties, process maps, mount table and kernel command line for known runtime markers.

The app uses targeted package visibility declarations instead of broad QUERY_ALL_PACKAGES access.

## RAM threshold
Android may report less memory than the marketed capacity because firmware and the kernel reserve some RAM. The current 11.0 decimal-GB kernel-visible threshold is provisional for the 12 GB device tier and must be calibrated on the OPPO Find X6 Pro before release.

## Limitations and release requirement
Local checks are heuristic. A sufficiently privileged attacker can hide packages, files, properties and process markers. A normal application cannot guarantee detection of every Root concealment or compromised kernel. Before production release, add platform integrity verification (such as Play Integrity where supported) and define a fail-closed policy for devices without a supported attestation path. The app must not claim that local checks detect all Root modules.
