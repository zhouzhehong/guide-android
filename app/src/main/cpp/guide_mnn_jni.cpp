#include <jni.h>
#include <llm/llm.hpp>
#include <cv/imgcodecs.hpp>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>

namespace {
using MNN::Transformer::ChatMessages;
using MNN::Transformer::Llm;

struct GuideSession {
    Llm* llm = nullptr;
    ChatMessages messages;
    std::mutex mutex;
    ~GuideSession() { if (llm) Llm::destroy(llm); }
};

std::string fromJava(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring toJava(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

void throwIllegalState(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_guide_assistant_model_MnnNative_nativeCreate(
    JNIEnv* env, jobject, jstring configPath, jstring systemPrompt) {
    const std::string path = fromJava(env, configPath);
    if (path.empty()) { throwIllegalState(env, "MNN model config path is empty."); return 0; }

    std::unique_ptr<GuideSession> session(new GuideSession());
    session->llm = Llm::createLLM(path);
    if (!session->llm) { throwIllegalState(env, "MNN could not create the Qwen model session."); return 0; }
    if (!session->llm->load()) { throwIllegalState(env, "MNN failed to load the local model. Check model files and available memory."); return 0; }

    const std::string system = fromJava(env, systemPrompt);
    if (!system.empty()) session->messages.emplace_back("system", system);
    return reinterpret_cast<jlong>(session.release());
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_guide_assistant_model_MnnNative_nativeGenerate(
    JNIEnv* env, jobject, jlong handle, jstring userText, jint maxNewTokens) {
    auto* session = reinterpret_cast<GuideSession*>(handle);
    if (!session || !session->llm) { throwIllegalState(env, "MNN session is not loaded."); return nullptr; }
    const std::string prompt = fromJava(env, userText);
    if (prompt.empty()) return toJava(env, "");

    std::lock_guard<std::mutex> guard(session->mutex);
    session->messages.emplace_back("user", prompt);
    std::ostringstream output;
    session->llm->response(session->messages, &output, nullptr, maxNewTokens > 0 ? maxNewTokens : 1024);
    const std::string answer = output.str();
    session->messages.emplace_back("assistant", answer);
    return toJava(env, answer);
}

extern "C" JNIEXPORT void JNICALL
Java_app_guide_assistant_model_MnnNative_nativeReset(JNIEnv*, jobject, jlong handle) {
    auto* session = reinterpret_cast<GuideSession*>(handle);
    if (!session || !session->llm) return;
    std::lock_guard<std::mutex> guard(session->mutex);
    session->llm->reset();
    const std::string system = session->messages.empty() ? std::string() : session->messages.front().second;
    session->messages.clear();
    if (!system.empty()) session->messages.emplace_back("system", system);
}

extern "C" JNIEXPORT void JNICALL
Java_app_guide_assistant_model_MnnNative_nativeRelease(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<GuideSession*>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_guide_assistant_model_MnnNative_nativeGenerateWithImage(
    JNIEnv* env, jobject, jlong handle, jstring userText, jbyteArray pngBytes, jint maxNewTokens) {
    auto* session = reinterpret_cast<GuideSession*>(handle);
    if (!session || !session->llm) {
        throwIllegalState(env, "MNN session is not loaded.");
        return nullptr;
    }
    if (!pngBytes) {
        throwIllegalState(env, "Screenshot image bytes are missing.");
        return nullptr;
    }

    const std::string task = fromJava(env, userText);
    const jsize length = env->GetArrayLength(pngBytes);
    if (length <= 0 || length > 16 * 1024 * 1024) {
        throwIllegalState(env, "Screenshot image size is invalid.");
        return nullptr;
    }

    std::vector<uint8_t> encoded(static_cast<size_t>(length));
    env->GetByteArrayRegion(
        pngBytes, 0, length,
        reinterpret_cast<jbyte*>(encoded.data())
    );
    if (env->ExceptionCheck()) {
        std::fill(encoded.begin(), encoded.end(), 0);
        return nullptr;
    }

    std::lock_guard<std::mutex> guard(session->mutex);
    auto image = MNN::CV::imdecode(encoded, MNN::CV::IMREAD_COLOR);
    std::fill(encoded.begin(), encoded.end(), 0);
    encoded.clear();
    encoded.shrink_to_fit();

    if (image.get() == nullptr || image->getInfo() == nullptr || image->getInfo()->dim.size() < 3) {
        throwIllegalState(env, "MNN could not decode the in-memory screenshot.");
        return nullptr;
    }

    const int height = image->getInfo()->dim[0];
    const int width = image->getInfo()->dim[1];
    if (width <= 0 || height <= 0 || width > 4096 || height > 8192) {
        throwIllegalState(env, "Screenshot dimensions are outside the supported range.");
        return nullptr;
    }

    MNN::Transformer::MultimodalPrompt prompt;
    prompt.prompt_template =
        "You are Guide's visual screen-understanding module. Analyze this screenshot only to help "
        "complete the user's explicit phone task. Describe visible UI text, controls, their approximate "
        "screen positions, and the safest next interaction. Do not infer hidden content. Never recommend "
        "payment, transfer, purchase, deletion, sending, posting, or account-security changes. "
        "User task: " + task + "\n<img>image_guide_screen</img>";

    MNN::Transformer::PromptImagePart imagePart;
    imagePart.image_data = image;
    imagePart.width = width;
    imagePart.height = height;
    prompt.images["image_guide_screen"] = imagePart;

    // Multimodal inference is an isolated turn. Reset before and after it so text-only
    // chat history is rebuilt from session->messages on its next turn.
    session->llm->reset();
    std::ostringstream output;
    session->llm->response(
        prompt, &output, nullptr,
        maxNewTokens > 0 ? maxNewTokens : 512
    );
    const std::string answer = output.str();

    // Best-effort overwrite of the decoded tensor before releasing its graph.
    // This is not a forensic guarantee against copies held by GPU/driver internals.
    if (image.get() != nullptr && image->getInfo() != nullptr) {
        auto* pixels = image->writeMap<uint8_t>();
        if (pixels) {
            std::memset(pixels, 0, image->getInfo()->size);
            image->unMap();
        }
    }
    prompt.images.clear();
    imagePart.image_data = MNN::Express::VARP();
    image = MNN::Express::VARP();
    session->llm->reset();

    if (answer.empty()) {
        throwIllegalState(env, "MNN visual inference returned an empty result.");
        return nullptr;
    }

    session->messages.emplace_back(
        "user", "User requested an operation that required a temporary screen screenshot: " + task
    );
    session->messages.emplace_back("assistant", answer);
    return toJava(env, answer);
}
