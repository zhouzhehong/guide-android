# Publishing Guide Android releases

## What is published

A version tag such as `v0.4.0` starts the Android Release workflow. It checks out the matching source and the pinned Alibaba MNN submodule, compiles the ARM64 MNN 3.6.2 runtime, builds a minified and resource-shrunk Release APK, verifies the APK signature, calculates SHA-256, and creates or updates a GitHub Release with both files attached.

The public download page is:

https://github.com/zhouzhehong/guide-android/releases

The APK includes the app and MNN runtime, but not Qwen model weights. Users download model weights separately from the in-app model manager.

## Signing key requirement

A stable Android signing key is mandatory for update compatibility. Never commit the keystore or passwords to this public repository. Store the following four values under GitHub repository Settings -> Secrets and variables -> Actions -> New repository secret:

| Secret name | Value |
|---|---|
| `GUIDE_RELEASE_KEYSTORE_BASE64` | Base64 encoding of the release .jks file |
| `GUIDE_RELEASE_STORE_PASSWORD` | Keystore password |
| `GUIDE_RELEASE_KEY_ALIAS` | Key alias |
| `GUIDE_RELEASE_KEY_PASSWORD` | Key password |

Keep an offline, encrypted backup of the keystore and passwords. Losing the signing key can prevent existing users from receiving normal in-place updates.

One way to prepare the keystore locally (run this on a trusted computer, never in the public repository):

```bash
keytool -genkeypair -v \
  -keystore guide-release.jks \
  -alias guide-release \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w 0 guide-release.jks
```

On Windows PowerShell, create the single-line Base64 value and copy it directly to the clipboard with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes(".\\guide-release.jks")) | Set-Clipboard
```

Copy the Base64 output into the `GUIDE_RELEASE_KEYSTORE_BASE64` secret, then enter the same passwords and alias into their respective secrets. Store the original .jks securely offline.

## Publish a version

1. Confirm the source is ready for public distribution and the CI build passes.
2. Create and push a semantic version tag such as `v0.4.0` on the commit to release.
3. The `Publish Android Release` workflow builds and signs the APK.
4. On success, download the APK and checksum from the Releases page.

The workflow also supports manual dispatch for an already-existing version tag. Do not reuse a released version tag for different application code except when deliberately replacing the release asset after a failed publication.

## Android package constraints

- Minimum OS: Android 17 / API 37.
- ABI: arm64-v8a.
- Release APK uses R8 and resource shrinking.
- Release signing is checked before publishing.
- The model is not included in the APK.
