#include <jni.h>
#include <llm/llm.hpp>
#include <cv/imgcodecs.hpp>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <sstream>
#include <streambuf>
#include <string>
#include <vector>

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

jstring toJavaUtf8(JNIEnv* env, const std::string& value) {
    std::vector<jchar> utf16;
    utf16.reserve(value.size());

    size_t index = 0;
    while (index < value.size()) {
        const unsigned char first = static_cast<unsigned char>(value[index]);
        uint32_t codePoint = 0xFFFD;
        size_t length = 1;

        if (first <= 0x7F) {
            codePoint = first;
        } else if (first >= 0xC2 && first <= 0xDF && index + 1 < value.size()) {
            const unsigned char b1 = static_cast<unsigned char>(value[index + 1]);
            if ((b1 & 0xC0) == 0x80) {
                codePoint = ((first & 0x1F) << 6) | (b1 & 0x3F);
                length = 2;
            }
        } else if (first >= 0xE0 && first <= 0xEF && index + 2 < value.size()) {
            const unsigned char b1 = static_cast<unsigned char>(value[index + 1]);
            const unsigned char b2 = static_cast<unsigned char>(value[index + 2]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                const uint32_t decoded = ((first & 0x0F) << 12) |
                    ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (decoded >= 0x800 && !(decoded >= 0xD800 && decoded <= 0xDFFF)) {
                    codePoint = decoded;
                    length = 3;
                }
            }
        } else if (first >= 0xF0 && first <= 0xF4 && index + 3 < value.size()) {
            const unsigned char b1 = static_cast<unsigned char>(value[index + 1]);
            const unsigned char b2 = static_cast<unsigned char>(value[index + 2]);
            const unsigned char b3 = static_cast<unsigned char>(value[index + 3]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                const uint32_t decoded = ((first & 0x07) << 18) |
                    ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                if (decoded >= 0x10000 && decoded <= 0x10FFFF) {
                    codePoint = decoded;
                    length = 4;
                }
            }
        }

        index += length;
        if (codePoint <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(codePoint));
        } else {
            codePoint -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (codePoint >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (codePoint & 0x3FF)));
        }
    }

    if (utf16.empty()) {
        static const jchar empty = 0;
        return env->NewString(&empty, 0);
    }
    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

void throwIllegalState(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
}

std::string removeThinkTextForHistory(std::string answer) {
    const std::string openTag = "<think>";
    const std::string closeTag = "</think>";

    size_t openPosition = answer.find(openTag);
    if (openPosition == std::string::npos) {
        const size_t closePosition = answer.find(closeTag);
        if (closePosition != std::string::npos) {
            answer.erase(0, closePosition + closeTag.size());
        }
        return answer;
    }

    while (openPosition != std::string::npos) {
        const size_t closePosition = answer.find(closeTag, openPosition + openTag.size());
        if (closePosition == std::string::npos) {
            answer.erase(openPosition);
            break;
        }
        answer.erase(openPosition, closePosition + closeTag.size() - openPosition);
        openPosition = answer.find(openTag);
    }
    return answer;
}

class Utf8ProgressStreamBuffer final : public std::streambuf {
public:
    Utf8ProgressStreamBuffer(JNIEnv* env, jobject callback, jmethodID onProgress)
        : env_(env), callback_(callback), onProgress_(onProgress) {}

    bool stopRequested() const { return stopRequested_; }
    bool callbackFailed() const { return callbackFailed_; }
    bool hasPendingEop() const { return pendingEop_; }
    void clearPendingEop() { pendingEop_ = false; }
    const std::string& answer() const { return answer_; }

    void flushEndOfStream() {
        if (!markerBuffer_.empty()) {
            emitUtf8(markerBuffer_);
            markerBuffer_.clear();
        }
        if (!utf8Buffer_.empty()) {
            notify(utf8Buffer_);
            utf8Buffer_.clear();
        }
    }

    void notifyEndOfStream() {
        if (!callback_ || env_->ExceptionCheck()) return;
        env_->CallBooleanMethod(callback_, onProgress_, static_cast<jstring>(nullptr));
        if (env_->ExceptionCheck()) {
            callbackFailed_ = true;
            stopRequested_ = true;
        }
    }

protected:
    std::streamsize xsputn(const char* source, std::streamsize count) override {
        if (source != nullptr && count > 0) {
            consume(source, static_cast<size_t>(count));
        }
        return count;
    }

    int_type overflow(int_type character) override {
        if (!traits_type::eq_int_type(character, traits_type::eof())) {
            const char byte = traits_type::to_char_type(character);
            consume(&byte, 1);
        }
        return traits_type::not_eof(character);
    }

    int sync() override { return 0; }

private:
    static size_t longestEopPrefixSuffix(const std::string& value) {
        static const std::string marker = "<eop>";
        const size_t maximum = std::min(value.size(), marker.size() - 1);
        for (size_t length = maximum; length > 0; --length) {
            if (value.compare(value.size() - length, length, marker, 0, length) == 0) {
                return length;
            }
        }
        return 0;
    }

    static int utf8Length(unsigned char first) {
        if ((first & 0x80) == 0) return 1;
        if ((first & 0xE0) == 0xC0) return 2;
        if ((first & 0xF0) == 0xE0) return 3;
        if ((first & 0xF8) == 0xF0) return 4;
        return 1;
    }

    void consume(const char* source, size_t count) {
        markerBuffer_.append(source, count);
        static const std::string marker = "<eop>";

        while (!markerBuffer_.empty()) {
            const size_t markerPosition = markerBuffer_.find(marker);
            if (markerPosition != std::string::npos) {
                if (markerPosition > 0) {
                    emitUtf8(markerBuffer_.substr(0, markerPosition));
                }
                markerBuffer_.erase(0, markerPosition + marker.size());
                pendingEop_ = true;
                continue;
            }

            const size_t keep = longestEopPrefixSuffix(markerBuffer_);
            const size_t safeLength = markerBuffer_.size() - keep;
            if (safeLength > 0) {
                emitUtf8(markerBuffer_.substr(0, safeLength));
                markerBuffer_.erase(0, safeLength);
            }
            break;
        }
    }

    void emitUtf8(const std::string& bytes) {
        if (bytes.empty()) return;
        answer_.append(bytes);
        utf8Buffer_.append(bytes);

        size_t completeLength = 0;
        while (completeLength < utf8Buffer_.size()) {
            const unsigned char first = static_cast<unsigned char>(utf8Buffer_[completeLength]);
            const int characterLength = utf8Length(first);
            if (completeLength + static_cast<size_t>(characterLength) > utf8Buffer_.size()) {
                break;
            }
            bool valid = true;
            for (int offset = 1; offset < characterLength; ++offset) {
                const unsigned char continuation =
                    static_cast<unsigned char>(utf8Buffer_[completeLength + static_cast<size_t>(offset)]);
                if ((continuation & 0xC0) != 0x80) {
                    valid = false;
                    break;
                }
            }
            completeLength += valid ? static_cast<size_t>(characterLength) : 1U;
        }

        if (completeLength > 0) {
            const std::string chunk = utf8Buffer_.substr(0, completeLength);
            utf8Buffer_.erase(0, completeLength);
            notify(chunk);
        }
    }

    void notify(const std::string& chunk) {
        if (chunk.empty() || stopRequested_ || callbackFailed_ || !callback_) return;
        jstring javaChunk = toJavaUtf8(env_, chunk);
        if (javaChunk == nullptr) {
            callbackFailed_ = true;
            stopRequested_ = true;
            return;
        }
        const jboolean shouldStop = env_->CallBooleanMethod(callback_, onProgress_, javaChunk);
        env_->DeleteLocalRef(javaChunk);
        if (env_->ExceptionCheck()) {
            callbackFailed_ = true;
            stopRequested_ = true;
        } else if (shouldStop == JNI_TRUE) {
            stopRequested_ = true;
        }
    }

    JNIEnv* env_;
    jobject callback_;
    jmethodID onProgress_;
    std::string markerBuffer_;
    std::string utf8Buffer_;
    std::string answer_;
    bool pendingEop_ = false;
    bool stopRequested_ = false;
    bool callbackFailed_ = false;
};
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
    JNIEnv* env, jobject, jlong handle, jstring userText, jint maxNewTokens, jobject progressCallback) {
    auto* session = reinterpret_cast<GuideSession*>(handle);
    if (!session || !session->llm) {
        throwIllegalState(env, "MNN session is not loaded.");
        return nullptr;
    }
    if (progressCallback == nullptr) {
        throwIllegalState(env, "MNN progress callback is missing.");
        return nullptr;
    }

    const std::string prompt = fromJava(env, userText);
    if (prompt.empty()) return toJavaUtf8(env, "");

    jclass callbackClass = env->GetObjectClass(progressCallback);
    if (callbackClass == nullptr) {
        throwIllegalState(env, "Could not resolve MNN progress callback class.");
        return nullptr;
    }
    jmethodID onProgress = env->GetMethodID(
        callbackClass,
        "onProgress",
        "(Ljava/lang/String;)Z"
    );
    env->DeleteLocalRef(callbackClass);
    if (onProgress == nullptr || env->ExceptionCheck()) {
        throwIllegalState(env, "MNN progress callback does not expose onProgress(String?).");
        return nullptr;
    }

    std::lock_guard<std::mutex> guard(session->mutex);
    session->messages.emplace_back("user", prompt);

    Utf8ProgressStreamBuffer streamBuffer(env, progressCallback, onProgress);
    std::ostream output(&streamBuffer);
    const int tokenLimit = maxNewTokens > 0 ? maxNewTokens : 1024;

    // Prefill the prompt and attach the streaming ostream. Individual decode steps
    // are then generated one token at a time so Kotlin can request a real stop.
    session->llm->response(session->messages, &output, "<eop>", 0);

    auto restoreRunningStatus = [&session]() {
        const auto* context = session->llm->getContext();
        if (context == nullptr) return;
        if (context->status == MNN::Transformer::LlmStatus::MAX_TOKENS_FINISHED ||
            context->status == MNN::Transformer::LlmStatus::NORMAL_FINISHED) {
            auto* mutableContext = const_cast<MNN::Transformer::LlmContext*>(context);
            mutableContext->status = MNN::Transformer::LlmStatus::RUNNING;
        }
    };
    restoreRunningStatus();

    int generatedTokens = 0;
    bool generationFinished = false;
    while (!streamBuffer.stopRequested() &&
           !generationFinished &&
           generatedTokens < tokenLimit) {
        session->llm->generate(1);
        ++generatedTokens;

        const auto* context = session->llm->getContext();
        if (context == nullptr) break;

        if (context->status == MNN::Transformer::LlmStatus::MAX_TOKENS_FINISHED &&
            !streamBuffer.stopRequested() &&
            generatedTokens < tokenLimit) {
            restoreRunningStatus();
            // The prebuilt Android MNN runtime may emit <eop> after each generate(1)
            // step. Suppress that intermediate marker and continue decoding.
            if (streamBuffer.hasPendingEop()) {
                streamBuffer.clearPendingEop();
            }
            continue;
        }

        if (context->status == MNN::Transformer::LlmStatus::NORMAL_FINISHED &&
            !streamBuffer.hasPendingEop() &&
            !streamBuffer.stopRequested() &&
            generatedTokens < tokenLimit) {
            restoreRunningStatus();
            continue;
        }

        if (streamBuffer.hasPendingEop() ||
            context->status == MNN::Transformer::LlmStatus::NORMAL_FINISHED ||
            context->status == MNN::Transformer::LlmStatus::INTERNAL_ERROR ||
            context->status == MNN::Transformer::LlmStatus::TIMEOUT) {
            streamBuffer.clearPendingEop();
            generationFinished = true;
        }
    }

    streamBuffer.flushEndOfStream();
    if (!streamBuffer.callbackFailed() && !env->ExceptionCheck()) {
        streamBuffer.notifyEndOfStream();
    }

    const std::string answer = streamBuffer.answer();
    const std::string historyAnswer = removeThinkTextForHistory(answer);
    if (!historyAnswer.empty()) {
        session->messages.emplace_back("assistant", historyAnswer);
        session->llm->syncPromptCache(session->messages);
    }
    return toJavaUtf8(env, answer);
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
    session->messages.emplace_back("assistant", removeThinkTextForHistory(answer));
    return toJavaUtf8(env, answer);
}
