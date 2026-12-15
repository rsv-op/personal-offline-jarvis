#include <android/log.h>
#include <jni.h>
#include <whisper.h>

#include <algorithm>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "JarvisWhisper"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
whisper_context *g_context = nullptr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_voiceassistant_engine_WhisperCppSttEngine_initContext(
        JNIEnv *env, jobject, jstring model_path) {
    const char *path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context != nullptr) whisper_free(g_context);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    g_context = whisper_init_from_file_with_params(path, params);
    env->ReleaseStringUTFChars(model_path, path);
    if (g_context == nullptr) {
        LOGE("whisper_init_from_file failed");
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_voiceassistant_engine_WhisperCppSttEngine_transcribePcm(
        JNIEnv *env, jobject, jfloatArray input, jint n_threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context == nullptr) return env->NewStringUTF("");
    const jsize count = env->GetArrayLength(input);
    if (count <= 0) return env->NewStringUTF("");
    std::vector<float> pcm(static_cast<size_t>(count));
    env->GetFloatArrayRegion(input, 0, count, pcm.data());
    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = std::max(1, std::min(static_cast<int>(n_threads), 8));
    params.language = "en";
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    if (whisper_full(g_context, params, pcm.data(), static_cast<int>(pcm.size())) != 0) {
        LOGE("whisper_full transcription failed");
        return env->NewStringUTF("");
    }
    std::string transcript;
    const int segments = whisper_full_n_segments(g_context);
    for (int i = 0; i < segments; ++i) {
        const char *segment = whisper_full_get_segment_text(g_context, i);
        if (segment != nullptr) transcript += segment;
    }
    return env->NewStringUTF(transcript.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_voiceassistant_engine_WhisperCppSttEngine_freeContext(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context != nullptr) {
        whisper_free(g_context);
        g_context = nullptr;
    }
}
