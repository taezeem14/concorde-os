#include "concorde_engine.hpp"

#include <jni.h>

#if defined(__ANDROID__)
#include <android/native_window_jni.h>
#endif

#include <string>
#include <vector>

namespace {

using concorde::engine::ContainerSupervisor;
using concorde::engine::EngineStatus;
using concorde::engine::toStatusCode;

[[nodiscard]] std::string jstringToStdString(JNIEnv* env, jstring jstr) {
    if (env == nullptr || jstr == nullptr) {
        return {};
    }
    const char* utfChars = env->GetStringUTFChars(jstr, nullptr);
    if (utfChars == nullptr) {
        return {};
    }
    const jsize utfLen = env->GetStringUTFLength(jstr);
    std::string result(utfChars, utfLen > 0 ? static_cast<size_t>(utfLen) : 0u);
    env->ReleaseStringUTFChars(jstr, utfChars);
    return result;
}

[[nodiscard]] std::vector<std::string> jobjectArrayToStringVector(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> out;
    if (env == nullptr || array == nullptr) {
        return out;
    }
    const jsize count = env->GetArrayLength(array);
    if (count <= 0) {
        return out;
    }
    out.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto* elem = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        if (elem != nullptr) {
            out.push_back(jstringToStdString(env, elem));
            env->DeleteLocalRef(elem);
        }
    }
    return out;
}

[[nodiscard]] jstring stdStringToJstring(JNIEnv* env, const std::string& str) {
    if (env == nullptr) {
        return nullptr;
    }
    return env->NewStringUTF(str.c_str());
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeInitContainer(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jstring rootfsDir,
    jstring nativeLibDir,
    jstring socketDir,
    jint ramLimitMb
) {
    const EngineStatus status = ContainerSupervisor::instance().initContainer(
        jstringToStdString(env, vmId),
        jstringToStdString(env, rootfsDir),
        jstringToStdString(env, nativeLibDir),
        jstringToStdString(env, socketDir),
        static_cast<int32_t>(ramLimitMb)
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeStartGuest(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jstring initPath,
    jobjectArray envVars
) {
    const EngineStatus status = ContainerSupervisor::instance().startGuest(
        jstringToStdString(env, vmId),
        jstringToStdString(env, initPath),
        jobjectArrayToStringVector(env, envVars)
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeStopGuest(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jboolean forceKill
) {
    const EngineStatus status = ContainerSupervisor::instance().stopGuest(
        jstringToStdString(env, vmId),
        forceKill == JNI_TRUE
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeAttachSurface(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jobject surface,
    jint width,
    jint height,
    jint dpi
) {
    if (env == nullptr || surface == nullptr) {
        return static_cast<jint>(toStatusCode(EngineStatus::InvalidArgument));
    }

#if defined(__ANDROID__)
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) {
        return static_cast<jint>(toStatusCode(EngineStatus::SurfaceAttachFailed));
    }

    const EngineStatus status = ContainerSupervisor::instance().attachSurface(
        jstringToStdString(env, vmId),
        window,
        static_cast<int32_t>(width),
        static_cast<int32_t>(height),
        static_cast<int32_t>(dpi)
    );

    // Balance initial reference acquired by ANativeWindow_fromSurface (SurfaceCompositor holds its own)
    ANativeWindow_release(window);
    return static_cast<jint>(toStatusCode(status));
#else
    (void)vmId;
    (void)width;
    (void)height;
    (void)dpi;
    return static_cast<jint>(toStatusCode(EngineStatus::SurfaceAttachFailed));
#endif
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDetachSurface(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId
) {
    const EngineStatus status = ContainerSupervisor::instance().detachSurface(
        jstringToStdString(env, vmId)
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDispatchTouchEvent(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jint action,
    jint pointerId,
    jfloat x,
    jfloat y,
    jfloat pressure,
    jlong eventTimeNs
) {
    const EngineStatus status = ContainerSupervisor::instance().dispatchTouchEvent(
        jstringToStdString(env, vmId),
        static_cast<int32_t>(action),
        static_cast<int32_t>(pointerId),
        static_cast<float>(x),
        static_cast<float>(y),
        static_cast<float>(pressure),
        static_cast<int64_t>(eventTimeNs)
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jint JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDispatchKeyEvent(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jint action,
    jint keyCode,
    jint metaState,
    jlong eventTimeNs
) {
    const EngineStatus status = ContainerSupervisor::instance().dispatchKeyEvent(
        jstringToStdString(env, vmId),
        static_cast<int32_t>(action),
        static_cast<int32_t>(keyCode),
        static_cast<int32_t>(metaState),
        static_cast<int64_t>(eventTimeNs)
    );
    return static_cast<jint>(toStatusCode(status));
}

JNIEXPORT jstring JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeSendControlMessage(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId,
    jstring jsonPayload
) {
    const std::string reply = ContainerSupervisor::instance().sendControlMessage(
        jstringToStdString(env, vmId),
        jstringToStdString(env, jsonPayload)
    );
    return stdStringToJstring(env, reply);
}

JNIEXPORT jstring JNICALL
Java_com_concorde_os_engine_ConcordeNativeBridge_nativeGetTrinityMetrics(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring vmId
) {
    const std::string metricsJson = ContainerSupervisor::instance().getTrinityMetricsJson(
        jstringToStdString(env, vmId)
    );
    return stdStringToJstring(env, metricsJson);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    if (vm == nullptr) {
        return JNI_ERR;
    }
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }

    static const JNINativeMethod kBridgeMethods[] = {
        {
            const_cast<char*>("nativeInitContainer"),
            const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeInitContainer)
        },
        {
            const_cast<char*>("nativeStartGuest"),
            const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeStartGuest)
        },
        {
            const_cast<char*>("nativeStopGuest"),
            const_cast<char*>("(Ljava/lang/String;Z)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeStopGuest)
        },
        {
            const_cast<char*>("nativeAttachSurface"),
            const_cast<char*>("(Ljava/lang/String;Landroid/view/Surface;III)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeAttachSurface)
        },
        {
            const_cast<char*>("nativeDetachSurface"),
            const_cast<char*>("(Ljava/lang/String;)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDetachSurface)
        },
        {
            const_cast<char*>("nativeDispatchTouchEvent"),
            const_cast<char*>("(Ljava/lang/String;IIFFFJ)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDispatchTouchEvent)
        },
        {
            const_cast<char*>("nativeDispatchKeyEvent"),
            const_cast<char*>("(Ljava/lang/String;IIIJ)I"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeDispatchKeyEvent)
        },
        {
            const_cast<char*>("nativeSendControlMessage"),
            const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeSendControlMessage)
        },
        {
            const_cast<char*>("nativeGetTrinityMetrics"),
            const_cast<char*>("(Ljava/lang/String;)Ljava/lang/String;"),
            reinterpret_cast<void*>(Java_com_concorde_os_engine_ConcordeNativeBridge_nativeGetTrinityMetrics)
        }
    };

    jclass bridgeClass = env->FindClass("com/concorde/os/engine/ConcordeNativeBridge");
    if (bridgeClass != nullptr) {
        const jint regRc = env->RegisterNatives(
            bridgeClass,
            kBridgeMethods,
            static_cast<jint>(sizeof(kBridgeMethods) / sizeof(kBridgeMethods[0]))
        );
        env->DeleteLocalRef(bridgeClass);
        if (regRc != JNI_OK) {
            CONCORDE_LOGE("RegisterNatives failed for ConcordeNativeBridge: rc=%d", static_cast<int>(regRc));
            return JNI_ERR;
        }
    } else {
        env->ExceptionClear();
    }

    CONCORDE_LOGI("ConcordeOS Native Engine loaded (C++20 JNI v1.6)");
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM* /*vm*/, void* /*reserved*/) {
    ContainerSupervisor::instance().shutdownAll();
}

} // extern "C"
