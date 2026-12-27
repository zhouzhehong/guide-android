# MNN Android runtime

Guide pins Alibaba MNN source tag 3.6.2 (7e3c6fb5225d3ccf22807ee641332669df34650d) as a Git submodule at third_party/MNN.

The Android Actions workflow builds the ARM64 LLM + Omni runtime using Android NDK 27.2.12479018 and packages libMNN.so. Omni is enabled because the Qwen3.5-4B-MNN model includes visual model assets and declares is_visual: true in llm_config.json. The JNI bridge uses MNN's MultimodalPrompt and MNN CV's in-memory imdecode; no screenshot file path is created.

The first integration targets text conversations and keeps a native ChatMessages history for multi-turn responses. The visual fallback performs an isolated multimodal turn, resets MNN state, then retains only the textual screen understanding in the chat history. The default official model config.json currently selects the CPU backend; OpenCL is compiled but not enabled by changing the downloaded model config. This is deliberate until OpenCL is benchmarked on the target phone.

Screenshot data is captured by the user-enabled accessibility service only when the requested task has no useful readable nodes. The screenshot is encoded in memory, sent directly to JNI, decoded to an MNN image tensor, and never written to an app file, gallery, Downloads or recycle bin. Byte arrays are zero-filled, bitmaps and HardwareBuffers are released, and the decoded image tensor is best-effort overwritten before release. Android/GPU/driver internals can make copies, so this is not a forensic guarantee of physical erasure.

Build from a clone with submodules:

    git clone --recurse-submodules https://github.com/zhouzhehong/guide-android.git

The implementation still requires CI compilation and physical OPPO Find X6 Pro validation. It is not a verified performance guarantee.

The Compose chat UI calls MnnLocalEngine after confirming the model package is installed. Model load and generation run on an IO dispatcher. The initial JNI adapter is synchronous at the generation boundary, so answers appear when a complete response is returned; token-by-token streaming is a follow-up enhancement.
