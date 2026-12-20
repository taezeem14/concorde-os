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
    const jsize utf16Len = env->GetStringLength(jstr);
    if (utf16Len <= 0) {
        return {};
    }
    const jchar* chars = env->GetStringChars(jstr, nullptr);
    if (chars == nullptr) {
        return {};
    }

    // Standard UTF-16 -> UTF-8 conversion (handles surrogate pairs / emojis without CheckJNI Modified UTF-8 aborts).
    std::string result;
    result.reserve(static_cast<size_t>(utf16Len));
    for (jsize i = 0; i < utf16Len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800u && cp <= 0xDBFFu && (i + 1) < utf16Len) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00u && low <= 0xDFFFu) {
                cp = 0x10000u + (((cp - 0xD800u) << 10u) | (low - 0xDC00u));
                ++i;
            } else {
                cp = 0xFFFDu;
            }
        } else if (cp >= 0xDC00u && cp <= 0xDFFFu) {
            cp = 0xFFFDu;
        }

        if (cp <= 0x7Fu) {
            result.push_back(static_cast<char>(cp));
        } else if (cp <= 0x7FFu) {
            result.push_back(static_cast<char>(0xC0u | (cp >> 6u)));
            result.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        } else if (cp <= 0xFFFFu) {
            result.push_back(static_cast<char>(0xE0u | (cp >> 12u)));
            result.push_back(static_cast<char>(0x80u | ((cp >> 6u) & 0x3Fu)));
            result.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        } else {
            result.push_back(static_cast<char>(0xF0u | (cp >> 18u)));
            result.push_back(static_cast<char>(0x80u | ((cp >> 12u) & 0x3Fu)));
            result.push_back(static_cast<char>(0x80u | ((cp >> 6u) & 0x3Fu)));
            result.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        }
    }

    env->ReleaseStringChars(jstr, chars);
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
    // Standard UTF-8 -> UTF-16 conversion passed to NewString() so non-BMP emojis never trip CheckJNI.
    std::vector<jchar> utf16;
    utf16.reserve(str.size());
    size_t i = 0;
    while (i < str.size()) {
        const uint8_t b0 = static_cast<uint8_t>(str[i]);
        uint32_t cp = 0xFFFDu;
        size_t adv = 1u;
        if (b0 < 0x80u) {
            cp = b0;
        } else if ((b0 & 0xE0u) == 0xC0u && i + 1u < str.size()) {
            const uint8_t b1 = static_cast<uint8_t>(str[i + 1u]);
            if ((b1 & 0xC0u) == 0x80u) {
                cp = ((b0 & 0x1Fu) << 6u) | (b1 & 0x3Fu);
                adv = 2u;
            }
        } else if ((b0 & 0xF0u) == 0xE0u && i + 2u < str.size()) {
            const uint8_t b1 = static_cast<uint8_t>(str[i + 1u]);
            const uint8_t b2 = static_cast<uint8_t>(str[i + 2u]);
            if ((b1 & 0xC0u) == 0x80u && (b2 & 0xC0u) == 0x80u) {
                cp = ((b0 & 0x0Fu) << 12u) | ((b1 & 0x3Fu) << 6u) | (b2 & 0x3Fu);
                adv = 3u;
            }
        } else if ((b0 & 0xF8u) == 0xF0u && i + 3u < str.size()) {
            const uint8_t b1 = static_cast<uint8_t>(str[i + 1u]);
            const uint8_t b2 = static_cast<uint8_t>(str[i + 2u]);
            const uint8_t b3 = static_cast<uint8_t>(str[i + 3u]);
            if ((b1 & 0xC0u) == 0x80u && (b2 & 0xC0u) == 0x80u && (b3 & 0xC0u) == 0x80u) {
                cp = ((b0 & 0x07u) << 18u) | ((b1 & 0x3Fu) << 12u) | ((b2 & 0x3Fu) << 6u) | (b3 & 0x3Fu);
                adv = 4u;
            }
        }
        i += adv;
        if (cp <= 0xFFFFu) {
            utf16.push_back(static_cast<jchar>(cp));
        } else if (cp <= 0x10FFFFu) {
            const uint32_t v = cp - 0x10000u;
            utf16.push_back(static_cast<jchar>(0xD800u | (v >> 10u)));
            utf16.push_back(static_cast<jchar>(0xDC00u | (v & 0x3FFu)));
        } else {
            utf16.push_back(static_cast<jchar>(0xFFFDu));
        }
    }
    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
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
