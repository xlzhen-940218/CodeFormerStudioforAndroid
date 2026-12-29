#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <MNN/Interpreter.hpp>
#include <MNN/MNNDefine.h>
#include <MNN/MNNForwardType.h>
#include <MNN/Tensor.hpp>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "CodeFormerMNN"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kModelSize = 512;

struct MnnEngineContext {
    std::unique_ptr<MNN::Interpreter> interpreter;
    MNN::Session* session = nullptr;
    MNNForwardType requestedBackend = MNN_FORWARD_OPENCL;
    int actualBackend = MNN_FORWARD_CPU;
    int64_t lastInferenceUs = 0;
    std::mutex mutex;
};

MNNForwardType mapBackendType(jint backendType) {
    switch (backendType) {
        case 1:
            return MNN_FORWARD_OPENCL;
        case 2:
            return MNN_FORWARD_VULKAN;
        case 0:
        default:
            return MNN_FORWARD_CPU;
    }
}

inline uint8_t floatToByte(float v) {
    float clamped = std::max(-1.0f, std::min(1.0f, v));
    float scaled = (clamped * 0.5f + 0.5f) * 255.0f;
    int iv = static_cast<int>(scaled + 0.5f);
    return static_cast<uint8_t>(std::max(0, std::min(255, iv)));
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_xlzhen_codeformer_engine_MnnGpuEngine_nativeCreateEngine(
        JNIEnv* env,
        jobject /* thiz */,
        jstring modelPathJ,
        jstring cachePathJ,
        jint backendType,
        jboolean useFp16,
        jint numThreads) {
    if (modelPathJ == nullptr) {
        return 0;
    }

    const char* modelPathC = env->GetStringUTFChars(modelPathJ, nullptr);
    std::string modelPath(modelPathC ? modelPathC : "");
    env->ReleaseStringUTFChars(modelPathJ, modelPathC);

    std::string cachePath;
    if (cachePathJ != nullptr) {
        const char* cachePathC = env->GetStringUTFChars(cachePathJ, nullptr);
        if (cachePathC) {
            cachePath = cachePathC;
        }
        env->ReleaseStringUTFChars(cachePathJ, cachePathC);
    }

    auto* ctx = new MnnEngineContext();
    ctx->interpreter.reset(MNN::Interpreter::createFromFile(modelPath.c_str()));
    if (!ctx->interpreter) {
        LOGE("Failed to load MNN model from %s", modelPath.c_str());
        delete ctx;
        return 0;
    }

    ctx->requestedBackend = mapBackendType(backendType);

    if (!cachePath.empty() &&
        (ctx->requestedBackend == MNN_FORWARD_OPENCL || ctx->requestedBackend == MNN_FORWARD_VULKAN)) {
        ctx->interpreter->setCacheFile(cachePath.c_str());
    }

    MNN::ScheduleConfig config;
    config.type = ctx->requestedBackend;
    config.numThread = std::max(1, static_cast<int>(numThreads));
    config.backupType = MNN_FORWARD_CPU;

    MNN::BackendConfig backendConfig;
    // MNN Vulkan uses R16G16B16A16_SFLOAT whenever precision != Precision_High,
    // which overflows in CodeFormer GroupNorm/Attention; use Precision_High for clean FP32 GPU compute.
    if (ctx->requestedBackend == MNN_FORWARD_VULKAN) {
        backendConfig.precision = MNN::BackendConfig::Precision_High;
    } else {
        backendConfig.precision = useFp16 ? MNN::BackendConfig::Precision_Low
                                          : MNN::BackendConfig::Precision_Normal;
    }
    backendConfig.power = MNN::BackendConfig::Power_High;
    backendConfig.memory = MNN::BackendConfig::Memory_Low;
    config.backendConfig = &backendConfig;

    ctx->session = ctx->interpreter->createSession(config);
    if (!ctx->session) {
        LOGE("Failed to create MNN session for backend %d", static_cast<int>(ctx->requestedBackend));
        delete ctx;
        return 0;
    }

    int runningBackends[4] = {0};
    if (ctx->interpreter->getSessionInfo(ctx->session, MNN::Interpreter::BACKENDS, runningBackends)) {
        if (runningBackends[0] == MNN_FORWARD_OPENCL) {
            ctx->actualBackend = 1;
        } else if (runningBackends[0] == MNN_FORWARD_VULKAN) {
            ctx->actualBackend = 2;
        } else {
            ctx->actualBackend = 0;
        }
    } else {
        ctx->actualBackend = static_cast<int>(backendType);
    }

    LOGI("MNN engine created. Requested=%d, Actual=%d, FP16=%d",
         static_cast<int>(ctx->requestedBackend), ctx->actualBackend, static_cast<int>(useFp16));

    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_xlzhen_codeformer_engine_MnnGpuEngine_nativeGetActualBackend(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle) {
    if (handle == 0) {
        return 0;
    }
    auto* ctx = reinterpret_cast<MnnEngineContext*>(handle);
    return static_cast<jint>(ctx->actualBackend);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_xlzhen_codeformer_engine_MnnGpuEngine_nativeGetLastInferenceTimeUs(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle) {
    if (handle == 0) {
        return 0;
    }
    auto* ctx = reinterpret_cast<MnnEngineContext*>(handle);
    return static_cast<jlong>(ctx->lastInferenceUs);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_xlzhen_codeformer_engine_MnnGpuEngine_nativeRunInference(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jobject inputBitmap,
        jobject outputBitmap,
        jfloat fidelityWeight) {
    if (handle == 0 || inputBitmap == nullptr || outputBitmap == nullptr) {
        return JNI_FALSE;
    }

    auto* ctx = reinterpret_cast<MnnEngineContext*>(handle);
    std::lock_guard<std::mutex> lock(ctx->mutex);

    AndroidBitmapInfo inInfo{};
    AndroidBitmapInfo outInfo{};
    if (AndroidBitmap_getInfo(env, inputBitmap, &inInfo) != ANDROID_BITMAP_RESULT_SUCCESS ||
        AndroidBitmap_getInfo(env, outputBitmap, &outInfo) != ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("AndroidBitmap_getInfo failed");
        return JNI_FALSE;
    }

    if (inInfo.width != kModelSize || inInfo.height != kModelSize ||
        outInfo.width != kModelSize || outInfo.height != kModelSize ||
        inInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        outInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        LOGE("Invalid bitmap dimensions or format: in=%dx%d out=%dx%d",
             inInfo.width, inInfo.height, outInfo.width, outInfo.height);
        return JNI_FALSE;
    }

    void* inPixelsRaw = nullptr;
    if (AndroidBitmap_lockPixels(env, inputBitmap, &inPixelsRaw) != ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("Failed to lock inputBitmap pixels");
        return JNI_FALSE;
    }

    auto inputs = ctx->interpreter->getSessionInputAll(ctx->session);
    if (inputs.empty()) {
        AndroidBitmap_unlockPixels(env, inputBitmap);
        LOGE("Model has no inputs");
        return JNI_FALSE;
    }

    MNN::Tensor* primaryInput = nullptr;
    auto inIt = inputs.find("input");
    if (inIt != inputs.end() && inIt->second != nullptr) {
        primaryInput = inIt->second;
    } else {
        primaryInput = ctx->interpreter->getSessionInput(ctx->session, nullptr);
    }
    if (!primaryInput) {
        AndroidBitmap_unlockPixels(env, inputBitmap);
        return JNI_FALSE;
    }

    // Prepare NCHW host tensor [1, 3, 512, 512] normalized to [-1, 1]
    std::vector<int> inputShape = {1, 3, kModelSize, kModelSize};
    std::unique_ptr<MNN::Tensor> hostInput(
            MNN::Tensor::create(inputShape, halide_type_of<float>(), nullptr, MNN::Tensor::CAFFE));
    float* dst = hostInput->host<float>();
    const int hw = kModelSize * kModelSize;
    float* dstR = dst;
    float* dstG = dst + hw;
    float* dstB = dst + hw * 2;

    const auto* srcBytes = static_cast<const uint8_t*>(inPixelsRaw);
    const float normScale = 2.0f / 255.0f;
    for (int y = 0; y < kModelSize; ++y) {
        const uint8_t* row = srcBytes + y * inInfo.stride;
        const int rowOffset = y * kModelSize;
        for (int x = 0; x < kModelSize; ++x) {
            const uint8_t* px = row + x * 4;
            const int idx = rowOffset + x;
            dstR[idx] = static_cast<float>(px[0]) * normScale - 1.0f;
            dstG[idx] = static_cast<float>(px[1]) * normScale - 1.0f;
            dstB[idx] = static_cast<float>(px[2]) * normScale - 1.0f;
        }
    }
    AndroidBitmap_unlockPixels(env, inputBitmap);

    primaryInput->copyFromHostTensor(hostInput.get());

    // Optional fidelity weight input ('weight' or 'w')
    MNN::Tensor* weightTensor = nullptr;
    auto weightIt = inputs.find("weight");
    if (weightIt != inputs.end() && weightIt->second != nullptr) {
        weightTensor = weightIt->second;
    } else {
        auto wIt = inputs.find("w");
        if (wIt != inputs.end() && wIt->second != nullptr) {
            weightTensor = wIt->second;
        }
    }
    if (weightTensor != nullptr) {
        auto wType = weightTensor->getType();
        std::unique_ptr<MNN::Tensor> hostW(
                MNN::Tensor::create(weightTensor->shape(), wType, nullptr, MNN::Tensor::CAFFE));
        if (hostW && hostW->elementSize() > 0) {
            if (wType.code == halide_type_float && wType.bits == 64) {
                hostW->host<double>()[0] = static_cast<double>(fidelityWeight);
            } else {
                hostW->host<float>()[0] = static_cast<float>(fidelityWeight);
            }
            weightTensor->copyFromHostTensor(hostW.get());
        }
    }

    const auto start = std::chrono::steady_clock::now();
    MNN::ErrorCode code = ctx->interpreter->runSession(ctx->session);
    const auto end = std::chrono::steady_clock::now();
    ctx->lastInferenceUs = std::chrono::duration_cast<std::chrono::microseconds>(end - start).count();

    if (code != MNN::NO_ERROR) {
        LOGE("MNN runSession failed with code %d", static_cast<int>(code));
        return JNI_FALSE;
    }

    if (ctx->requestedBackend == MNN_FORWARD_OPENCL || ctx->requestedBackend == MNN_FORWARD_VULKAN) {
        ctx->interpreter->updateCacheFile(ctx->session);
    }

    MNN::Tensor* primaryOutput = ctx->interpreter->getSessionOutput(ctx->session, "output");
    if (!primaryOutput) {
        primaryOutput = ctx->interpreter->getSessionOutput(ctx->session, nullptr);
    }
    if (!primaryOutput) {
        LOGE("Model has no output");
        return JNI_FALSE;
    }

    std::vector<int> outputShape = {1, 3, kModelSize, kModelSize};
    std::unique_ptr<MNN::Tensor> hostOutput(
            MNN::Tensor::create(outputShape, halide_type_of<float>(), nullptr, MNN::Tensor::CAFFE));
    primaryOutput->copyToHostTensor(hostOutput.get());

    void* outPixelsRaw = nullptr;
    if (AndroidBitmap_lockPixels(env, outputBitmap, &outPixelsRaw) != ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("Failed to lock outputBitmap pixels");
        return JNI_FALSE;
    }

    const float* outPtr = hostOutput->host<float>();
    const float* outR = outPtr;
    const float* outG = outPtr + hw;
    const float* outB = outPtr + hw * 2;
    auto* outBytes = static_cast<uint8_t*>(outPixelsRaw);

    for (int y = 0; y < kModelSize; ++y) {
        uint8_t* row = outBytes + y * outInfo.stride;
        const int rowOffset = y * kModelSize;
        for (int x = 0; x < kModelSize; ++x) {
            uint8_t* px = row + x * 4;
            const int idx = rowOffset + x;
            px[0] = floatToByte(outR[idx]);
            px[1] = floatToByte(outG[idx]);
            px[2] = floatToByte(outB[idx]);
            px[3] = 255;
        }
    }

    AndroidBitmap_unlockPixels(env, outputBitmap);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_xlzhen_codeformer_engine_MnnGpuEngine_nativeReleaseEngine(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle) {
    if (handle == 0) {
        return;
    }
    auto* ctx = reinterpret_cast<MnnEngineContext*>(handle);
    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        if (ctx->interpreter && ctx->session) {
            ctx->interpreter->releaseSession(ctx->session);
            ctx->session = nullptr;
        }
        ctx->interpreter.reset();
    }
    delete ctx;
}
