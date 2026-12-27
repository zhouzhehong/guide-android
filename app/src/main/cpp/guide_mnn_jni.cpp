#include <jni.h>
#include <llm/llm.hpp>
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