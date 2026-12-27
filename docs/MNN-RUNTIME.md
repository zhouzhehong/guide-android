# MNN Android runtime

Guide pins Alibaba MNN source tag 3.6.2 (`7e3c6fb5225d3ccf22807ee641332669df34650d`) as a Git submodule at `third_party/MNN`.

The Android Actions workflow builds the ARM64 LLM runtime using Android NDK 27.2.12479018 and packages `libMNN.so`. Guide then builds a minimal JNI bridge and uses the official MNN Llm API. The official MNN Chat application UI is not imported; Guide owns its Compose interface.

The first integration targets text conversations and keeps a native ChatMessages history for multi-turn responses. The native library is compiled with OpenCL support, but the official Qwen3.5-4B-MNN config.json defaults to backend_type=cpu; this first release uses the model's default CPU backend until OpenCL is benchmarked on the target phone. The package includes visual assets, but image prompting is not enabled in this first runtime integration.

Build from a clone with submodules:

```sh
git clone --recurse-submodules https://github.com/zhouzhehong/guide-android.git
```

The initial build still requires CI validation and OPPO Find X6 Pro testing. It is not a verified performance guarantee.

The Compose chat UI now calls `MnnLocalEngine` after confirming the model package is installed. Model load and generation run on an IO dispatcher. The initial JNI adapter is synchronous at the generation boundary, so answers appear when a complete response is returned; token-by-token streaming is a follow-up enhancement.
