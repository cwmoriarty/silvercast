#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <cstdlib>
#include <cstring>
#include <cstdio>
#include <string>
#include <atomic>

extern "C" {
#include "raop.h"
#include "dnssd.h"
#include "stream.h"
#include "logger.h"
}

#define LOG_TAG "SilvercastAirPlay"
#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define ALOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define ALOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

JavaVM *g_vm = nullptr;
pthread_key_t g_detach_key;
pthread_once_t g_key_once = PTHREAD_ONCE_INIT;

void detach_current_thread(void *value) {
    if (value != nullptr && g_vm != nullptr) {
        g_vm->DetachCurrentThread();
    }
}

void create_detach_key() {
    pthread_key_create(&g_detach_key, detach_current_thread);
}

JNIEnv *get_jni_env() {
    if (!g_vm) return nullptr;
    JNIEnv *env = nullptr;
    jint status = g_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (status == JNI_OK) {
        return env;
    }
    if (status == JNI_EDETACHED) {
        pthread_once(&g_key_once, create_detach_key);
        if (g_vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
            pthread_setspecific(g_detach_key, reinterpret_cast<void *>(1));
            return env;
        }
    }
    return nullptr;
}

struct UxPlayContext {
    raop_t *raop = nullptr;
    dnssd_t *dnssd = nullptr;
    jobject listenerGlobalRef = nullptr;
    unsigned short boundPort = 0;
    std::string publicKeyHex;
    std::atomic<bool> alive{true};

    jmethodID onClientConnected = nullptr;
    jmethodID onClientDisconnected = nullptr;
    jmethodID onAudioData = nullptr;
    jmethodID onAudioFlush = nullptr;
    jmethodID onVolumeDb = nullptr;
    jmethodID onMetadataDmap = nullptr;
    jmethodID onCoverArt = nullptr;
    jmethodID onMirroringStarted = nullptr;
    jmethodID onVideoNal = nullptr;
    jmethodID onVideoUrl = nullptr;
    jmethodID onVideoStop = nullptr;
};

static bool is_codec_config_nal(const unsigned char *data, int len, bool is_h265) {
    if (!data || len < 5) return false;
    int offset = 0;
    if (data[0] == 0x00 && data[1] == 0x00 && data[2] == 0x00 && data[3] == 0x01) {
        offset = 4;
    } else if (data[0] == 0x00 && data[1] == 0x00 && data[2] == 0x01) {
        offset = 3;
    } else {
        return false;
    }
    if (offset >= len) return false;
    if (is_h265) {
        int nalType = (data[offset] >> 1) & 0x3F;
        return nalType == 32 || nalType == 33 || nalType == 34; // VPS/SPS/PPS
    } else {
        int nalType = data[offset] & 0x1F;
        return nalType == 7 || nalType == 8; // SPS/PPS
    }
}

void cb_log(void *cls, int level, const char *msg) {
    (void) cls;
    if (!msg) return;
    if (level <= LOGGER_ERR) {
        ALOGE("%s", msg);
    } else if (level <= LOGGER_WARNING) {
        ALOGW("%s", msg);
    }
}

void cb_conn_init(void *cls) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onClientConnected) return;
    jstring name = env->NewStringUTF("AirPlay Device");
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onClientConnected, name);
    env->DeleteLocalRef(name);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_conn_destroy(void *cls) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onClientDisconnected) return;
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onClientDisconnected);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_conn_reset(void *cls, int reason) {
    (void) reason;
    cb_conn_destroy(cls);
}

void cb_report_client_request(void *cls, char *deviceid, char *model, char *name, bool *admit) {
    (void) deviceid;
    (void) model;
    if (admit) *admit = true;
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !name) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onClientConnected) return;
    jstring jName = env->NewStringUTF(name);
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onClientConnected, jName);
    env->DeleteLocalRef(jName);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_audio_process(void *cls, raop_ntp_t *ntp, audio_decode_struct *data) {
    (void) ntp;
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !data || !data->data || data->data_len <= 0) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onAudioData) return;

    jbyteArray arr = env->NewByteArray(data->data_len);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, data->data_len, reinterpret_cast<const jbyte *>(data->data));
    env->CallVoidMethod(
        ctx->listenerGlobalRef,
        ctx->onAudioData,
        arr,
        static_cast<jint>(data->data_len),
        static_cast<jint>(data->ct),
        static_cast<jint>(44100),
        static_cast<jint>(2)
    );
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_audio_flush(void *cls) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onAudioFlush) return;
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onAudioFlush);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_audio_set_volume(void *cls, float volume) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onVolumeDb) return;
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onVolumeDb, static_cast<jfloat>(volume));
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_audio_set_metadata(void *cls, const void *buffer, int buflen) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !buffer || buflen <= 0) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onMetadataDmap) return;

    jbyteArray arr = env->NewByteArray(buflen);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, buflen, reinterpret_cast<const jbyte *>(buffer));
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onMetadataDmap, arr);
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_audio_set_coverart(void *cls, const void *buffer, int buflen) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !buffer || buflen <= 0) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onCoverArt) return;

    jbyteArray arr = env->NewByteArray(buflen);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, buflen, reinterpret_cast<const jbyte *>(buffer));
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onCoverArt, arr);
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

int cb_video_set_codec_and_size(
    void *cls,
    video_codec_t codec,
    unsigned short width_source,
    unsigned short height_source,
    unsigned short x_offset,
    unsigned short y_offset,
    unsigned short width,
    unsigned short height
) {
    (void) codec;
    (void) x_offset;
    (void) y_offset;
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return 0;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onMirroringStarted) return 0;

    int w = width > 0 ? width : (width_source > 0 ? width_source : 1920);
    int h = height > 0 ? height : (height_source > 0 ? height_source : 1080);
    jstring jName = env->NewStringUTF("AirPlay Mirroring");
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onMirroringStarted, jName, static_cast<jint>(w), static_cast<jint>(h));
    env->DeleteLocalRef(jName);
    if (env->ExceptionCheck()) env->ExceptionClear();
    return 0;
}

void cb_video_process(void *cls, raop_ntp_t *ntp, video_decode_struct *data) {
    (void) ntp;
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !data || !data->data || data->data_len <= 0) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onVideoNal) return;

    jbyteArray arr = env->NewByteArray(data->data_len);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, data->data_len, reinterpret_cast<const jbyte *>(data->data));
    jboolean isConfig = is_codec_config_nal(data->data, data->data_len, data->is_h265) ? JNI_TRUE : JNI_FALSE;
    jboolean isH265 = data->is_h265 ? JNI_TRUE : JNI_FALSE;
    env->CallVoidMethod(
        ctx->listenerGlobalRef,
        ctx->onVideoNal,
        arr,
        static_cast<jlong>(data->ntp_time_local),
        isConfig,
        isH265
    );
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_on_video_play(void *cls, const char *location, const float start_position) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load() || !location) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onVideoUrl) return;
    jstring jUrl = env->NewStringUTF(location);
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onVideoUrl, jUrl, static_cast<jfloat>(start_position));
    env->DeleteLocalRef(jUrl);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void cb_on_video_stop(void *cls) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    if (!ctx || !ctx->alive.load()) return;
    JNIEnv *env = get_jni_env();
    if (!env || !ctx->onVideoStop) return;
    env->CallVoidMethod(ctx->listenerGlobalRef, ctx->onVideoStop);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_cwmoriarty_silvercast_airplay_UxPlayNativeBridge_nativeStartServer(
    JNIEnv *env,
    jobject thiz,
    jstring jDeviceName,
    jbyteArray jHwAddress,
    jint raopPort,
    jint airplayPort,
    jstring jKeyFilePath,
    jobject listener
) {
    (void) thiz;
    (void) airplayPort;
    if (!jDeviceName || !jHwAddress || !listener) return 0L;

    const char *nameChars = env->GetStringUTFChars(jDeviceName, nullptr);
    std::string deviceName = nameChars ? nameChars : "Silvercast";
    if (nameChars) env->ReleaseStringUTFChars(jDeviceName, nameChars);

    std::string keyFilePath;
    if (jKeyFilePath) {
        const char *kf = env->GetStringUTFChars(jKeyFilePath, nullptr);
        if (kf) {
            keyFilePath = kf;
            env->ReleaseStringUTFChars(jKeyFilePath, kf);
        }
    }

    jsize hwLen = env->GetArrayLength(jHwAddress);
    if (hwLen < 6) return 0L;
    unsigned char hwBytes[6];
    env->GetByteArrayRegion(jHwAddress, 0, 6, reinterpret_cast<jbyte *>(hwBytes));

    char macStr[32];
    snprintf(macStr, sizeof(macStr), "%02X:%02X:%02X:%02X:%02X:%02X",
             hwBytes[0], hwBytes[1], hwBytes[2], hwBytes[3], hwBytes[4], hwBytes[5]);

    auto *ctx = new UxPlayContext();
    ctx->listenerGlobalRef = env->NewGlobalRef(listener);

    jclass cls = env->GetObjectClass(listener);
    ctx->onClientConnected = env->GetMethodID(cls, "onClientConnected", "(Ljava/lang/String;)V");
    ctx->onClientDisconnected = env->GetMethodID(cls, "onClientDisconnected", "()V");
    ctx->onAudioData = env->GetMethodID(cls, "onAudioData", "([BIIII)V");
    ctx->onAudioFlush = env->GetMethodID(cls, "onAudioFlush", "()V");
    ctx->onVolumeDb = env->GetMethodID(cls, "onVolumeDb", "(F)V");
    ctx->onMetadataDmap = env->GetMethodID(cls, "onMetadataDmap", "([B)V");
    ctx->onCoverArt = env->GetMethodID(cls, "onCoverArt", "([B)V");
    ctx->onMirroringStarted = env->GetMethodID(cls, "onMirroringStarted", "(Ljava/lang/String;II)V");
    ctx->onVideoNal = env->GetMethodID(cls, "onVideoNal", "([BJZZ)V");
    ctx->onVideoUrl = env->GetMethodID(cls, "onVideoUrl", "(Ljava/lang/String;F)V");
    ctx->onVideoStop = env->GetMethodID(cls, "onVideoStop", "()V");
    env->DeleteLocalRef(cls);

    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        delete ctx;
        return 0L;
    }

    int dnssdErr = 0;
    ctx->dnssd = dnssd_init(
        deviceName.c_str(),
        static_cast<int>(deviceName.size()),
        reinterpret_cast<const char *>(hwBytes),
        6,
        0,
        &dnssdErr
    );
    if (!ctx->dnssd) {
        ALOGE("dnssd_init failed: %d", dnssdErr);
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        delete ctx;
        return 0L;
    }

    raop_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.cls = ctx;
    cbs.conn_init = cb_conn_init;
    cbs.conn_destroy = cb_conn_destroy;
    cbs.conn_reset = cb_conn_reset;
    cbs.report_client_request = cb_report_client_request;
    cbs.audio_process = cb_audio_process;
    cbs.audio_flush = cb_audio_flush;
    cbs.audio_set_volume = cb_audio_set_volume;
    cbs.audio_set_metadata = cb_audio_set_metadata;
    cbs.audio_set_coverart = cb_audio_set_coverart;
    cbs.video_set_codec_and_size = cb_video_set_codec_and_size;
    cbs.video_process = cb_video_process;
    cbs.on_video_play = cb_on_video_play;
    cbs.on_video_stop = cb_on_video_stop;

    ntp_global_init();
    ctx->raop = raop_init(&cbs);
    if (!ctx->raop) {
        ALOGE("raop_init failed");
        dnssd_destroy(ctx->dnssd);
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        delete ctx;
        return 0L;
    }

    raop_set_log_callback(ctx->raop, cb_log, ctx);
    raop_set_log_level(ctx->raop, LOGGER_WARNING);

    // nohold = 1 lets a new AirPlay sender cleanly take over from an older session
    if (raop_init2(ctx->raop, 1, macStr, keyFilePath.c_str()) != 0) {
        ALOGE("raop_init2 failed");
        raop_destroy(ctx->raop);
        dnssd_destroy(ctx->dnssd);
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        delete ctx;
        return 0L;
    }

    raop_set_plist(ctx->raop, "width", 1920);
    raop_set_plist(ctx->raop, "height", 1080);
    raop_set_plist(ctx->raop, "refreshRate", 60);
    raop_set_plist(ctx->raop, "maxFPS", 30);
    raop_set_plist(ctx->raop, "hls", 1);

    unsigned short tcpPorts[2] = { static_cast<unsigned short>(raopPort > 0 ? raopPort : 0), 0 };
    unsigned short udpPorts[3] = { 0, 0, 0 };
    raop_set_tcp_ports(ctx->raop, tcpPorts);
    raop_set_udp_ports(ctx->raop, udpPorts);

    unsigned short port = raop_get_port(ctx->raop);
    if (raop_start_httpd(ctx->raop, &port) < 0) {
        ALOGE("raop_start_httpd failed");
        raop_destroy(ctx->raop);
        dnssd_destroy(ctx->dnssd);
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        delete ctx;
        return 0L;
    }
    raop_set_port(ctx->raop, port);
    raop_set_dnssd(ctx->raop, ctx->dnssd);

    ctx->boundPort = port;
    if (ctx->dnssd->pk) {
        ctx->publicKeyHex = ctx->dnssd->pk;
    }

    ALOGI("UxPlay AirPlay 2 server started on port %u", static_cast<unsigned>(port));
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_cwmoriarty_silvercast_airplay_UxPlayNativeBridge_nativeGetPublicKeyHex(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void) thiz;
    auto *ctx = reinterpret_cast<UxPlayContext *>(handle);
    if (!ctx || ctx->publicKeyHex.empty()) return nullptr;
    return env->NewStringUTF(ctx->publicKeyHex.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_cwmoriarty_silvercast_airplay_UxPlayNativeBridge_nativeGetBoundPort(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void) env;
    (void) thiz;
    auto *ctx = reinterpret_cast<UxPlayContext *>(handle);
    if (!ctx) return 0;
    return static_cast<jint>(ctx->boundPort);
}

extern "C" JNIEXPORT void JNICALL
Java_com_cwmoriarty_silvercast_airplay_UxPlayNativeBridge_nativeDisconnectClient(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void) env;
    (void) thiz;
    auto *ctx = reinterpret_cast<UxPlayContext *>(handle);
    if (!ctx || !ctx->raop) return;
    raop_remove_known_connections(ctx->raop);
    raop_remove_hls_connections(ctx->raop);
}

extern "C" JNIEXPORT void JNICALL
Java_com_cwmoriarty_silvercast_airplay_UxPlayNativeBridge_nativeStopServer(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void) thiz;
    auto *ctx = reinterpret_cast<UxPlayContext *>(handle);
    if (!ctx) return;
    ctx->alive.store(false);
    if (ctx->raop) {
        raop_stop_httpd(ctx->raop);
        raop_destroy(ctx->raop);
        ctx->raop = nullptr;
    }
    if (ctx->dnssd) {
        dnssd_destroy(ctx->dnssd);
        ctx->dnssd = nullptr;
    }
    if (ctx->listenerGlobalRef) {
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        ctx->listenerGlobalRef = nullptr;
    }
    delete ctx;
}
