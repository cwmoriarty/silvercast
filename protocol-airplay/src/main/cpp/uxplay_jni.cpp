#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <cstdlib>
#include <cstring>
#include <cstdio>
#include <string>
#include <atomic>
#include <mutex>
#include <vector>

extern "C" {
#include "raop.h"
#include "dnssd.h"
#include "stream.h"
#include "logger.h"
#include "alac.h"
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

alac_file *create_raop_alac_decoder() {
    alac_file *alac = alac_create(16, 2);
    if (!alac) return nullptr;
    // Standard AirPlay RAOP ALAC fmtp: 352 0 16 40 10 14 2 255 0 0 44100
    alac->setinfo_max_samples_per_frame = 352;
    alac->setinfo_7a = 0;
    alac->setinfo_sample_size = 16;
    alac->setinfo_rice_historymult = 40;
    alac->setinfo_rice_initialhistory = 10;
    alac->setinfo_rice_kmodifier = 14;
    alac->setinfo_7f = 2;
    alac->setinfo_80 = 255;
    alac->setinfo_82 = 0;
    alac->setinfo_86 = 0;
    alac->setinfo_8a_rate = 44100;
    alac_allocate_buffers(alac);
    return alac;
}

struct UxPlayContext {
    raop_t *raop = nullptr;
    dnssd_t *dnssd = nullptr;
    alac_file *alac = nullptr;
    std::mutex alacMutex;
    std::vector<unsigned char> alacPcmBuf;
    jobject listenerGlobalRef = nullptr;
    unsigned short boundPort = 0;
    std::string publicKeyHex;
    std::atomic<bool> alive{true};
    std::atomic<float> volumeDb{-6.0f};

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

void cb_conn_feedback(void *cls) {
    (void) cls;
}

void cb_video_pause(void *cls) {
    (void) cls;
}

void cb_video_resume(void *cls) {
    (void) cls;
}

void cb_video_flush(void *cls) {
    (void) cls;
}

void cb_video_reset(void *cls, reset_type_t reset_type) {
    if (reset_type == RESET_TYPE_ON_VIDEO_PLAY) return;
    cb_conn_destroy(cls);
}

double cb_audio_set_client_volume(void *cls) {
    auto *ctx = static_cast<UxPlayContext *>(cls);
    return ctx ? static_cast<double>(ctx->volumeDb.load()) : -6.0;
}

void cb_audio_stop_coverart_rendering(void *cls) {
    (void) cls;
}

void cb_audio_remote_control_id(void *cls, const char *dacp_id, const char *active_remote_header) {
    (void) cls;
    (void) dacp_id;
    (void) active_remote_header;
}

void cb_audio_set_progress(void *cls, uint32_t *start, uint32_t *curr, uint32_t *end) {
    (void) cls;
    (void) start;
    (void) curr;
    (void) end;
}

void cb_audio_get_format(
    void *cls,
    unsigned char *ct,
    unsigned short *spf,
    bool *usingScreen,
    bool *isMedia,
    uint64_t *audioFormat
) {
    (void) cls;
    (void) ct;
    (void) spf;
    (void) usingScreen;
    (void) isMedia;
    (void) audioFormat;
}

void cb_mirror_video_running(void *cls, bool is_running) {
    (void) cls;
    (void) is_running;
}

void cb_display_pin(void *cls, char *pin) {
    (void) cls;
    (void) pin;
}

void cb_register_client(void *cls, const char *device_id, const char *pk_str, const char *name) {
    (void) cls;
    (void) device_id;
    (void) pk_str;
    (void) name;
}

bool cb_check_register(void *cls, const char *pk_str) {
    (void) cls;
    (void) pk_str;
    return true;
}

const char *cb_passwd(void *cls, int *len) {
    (void) cls;
    if (len) *len = 0;
    return nullptr;
}

void cb_export_dacp(void *cls, const char *active_remote, const char *dacp_id) {
    (void) cls;
    (void) active_remote;
    (void) dacp_id;
}

void cb_get_custom_profile(void *cls, const char **custom_profile) {
    (void) cls;
    if (custom_profile) *custom_profile = nullptr;
}

void cb_on_video_scrub(void *cls, const float position) {
    (void) cls;
    (void) position;
}

void cb_on_video_rate(void *cls, const float rate) {
    (void) cls;
    (void) rate;
}

void cb_on_video_acquire_playback_info(void *cls, playback_info_t *playback_video) {
    (void) cls;
    if (!playback_video) return;
    memset(playback_video, 0, sizeof(playback_info_t));
    playback_video->ready_to_play = true;
    playback_video->rate = 1.0f;
}

float cb_on_video_playlist_remove(void *cls) {
    (void) cls;
    return 0.0f;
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

    const unsigned char *payload = data->data;
    int payloadLen = data->data_len;
    int codecType = static_cast<int>(data->ct);

    if (data->ct == 2) {
        // Decode Apple Lossless (ALAC) natively to 16-bit stereo PCM
        std::lock_guard<std::mutex> guard(ctx->alacMutex);
        if (!ctx->alac) {
            ctx->alac = create_raop_alac_decoder();
            ctx->alacPcmBuf.resize(4096 * 4);
        }
        if (!ctx->alac) return;
        int outSize = static_cast<int>(ctx->alacPcmBuf.size());
        alac_decode_frame(ctx->alac, data->data, ctx->alacPcmBuf.data(), &outSize);
        if (outSize <= 0) return;
        payload = ctx->alacPcmBuf.data();
        payloadLen = outSize;
        codecType = 1; // CODEC_PCM
    }

    jbyteArray arr = env->NewByteArray(payloadLen);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, payloadLen, reinterpret_cast<const jbyte *>(payload));
    env->CallVoidMethod(
        ctx->listenerGlobalRef,
        ctx->onAudioData,
        arr,
        static_cast<jint>(payloadLen),
        static_cast<jint>(codecType),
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
    ctx->volumeDb.store(volume);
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
    // ntp_time_local is in nanoseconds; convert to microseconds for MediaCodec PTS
    jlong ptsUs = static_cast<jlong>(data->ntp_time_local / 1000ULL);
    jboolean isH265 = data->is_h265 ? JNI_TRUE : JNI_FALSE;
    env->CallVoidMethod(
        ctx->listenerGlobalRef,
        ctx->onVideoNal,
        arr,
        ptsUs,
        JNI_FALSE,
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
    // Enable bit 42 (SupportsScreenMultiCodec -> H.265/HEVC mirroring support)
    dnssd_set_airplay_features(ctx->dnssd, 42, 1);

    raop_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.cls = ctx;
    cbs.conn_init = cb_conn_init;
    cbs.conn_destroy = cb_conn_destroy;
    cbs.conn_reset = cb_conn_reset;
    cbs.conn_feedback = cb_conn_feedback;
    cbs.report_client_request = cb_report_client_request;
    cbs.audio_process = cb_audio_process;
    cbs.audio_flush = cb_audio_flush;
    cbs.audio_set_client_volume = cb_audio_set_client_volume;
    cbs.audio_set_volume = cb_audio_set_volume;
    cbs.audio_set_metadata = cb_audio_set_metadata;
    cbs.audio_set_coverart = cb_audio_set_coverart;
    cbs.audio_stop_coverart_rendering = cb_audio_stop_coverart_rendering;
    cbs.audio_remote_control_id = cb_audio_remote_control_id;
    cbs.audio_set_progress = cb_audio_set_progress;
    cbs.audio_get_format = cb_audio_get_format;
    cbs.video_process = cb_video_process;
    cbs.video_pause = cb_video_pause;
    cbs.video_resume = cb_video_resume;
    cbs.video_flush = cb_video_flush;
    cbs.video_reset = cb_video_reset;
    cbs.video_set_codec_and_size = cb_video_set_codec_and_size;
    cbs.mirror_video_running = cb_mirror_video_running;
    cbs.display_pin = cb_display_pin;
    cbs.register_client = cb_register_client;
    cbs.check_register = cb_check_register;
    cbs.passwd = cb_passwd;
    cbs.export_dacp = cb_export_dacp;
    cbs.get_custom_profile = cb_get_custom_profile;
    cbs.on_video_play = cb_on_video_play;
    cbs.on_video_scrub = cb_on_video_scrub;
    cbs.on_video_rate = cb_on_video_rate;
    cbs.on_video_stop = cb_on_video_stop;
    cbs.on_video_acquire_playback_info = cb_on_video_acquire_playback_info;
    cbs.on_video_playlist_remove = cb_on_video_playlist_remove;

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

    // tcp[0] = mirror_data_lport (0 = dynamic), tcp[1] = raop httpd port
    unsigned short desiredPort = static_cast<unsigned short>(raopPort > 0 ? raopPort : 0);
    unsigned short tcpPorts[2] = { 0, desiredPort };
    unsigned short udpPorts[3] = { 0, 0, 0 };
    raop_set_tcp_ports(ctx->raop, tcpPorts);
    raop_set_udp_ports(ctx->raop, udpPorts);

    unsigned short port = raop_get_port(ctx->raop);
    if (raop_start_httpd(ctx->raop, &port) < 0) {
        // Fallback to ephemeral port if desiredPort is occupied
        port = 0;
        unsigned short fallbackTcp[2] = { 0, 0 };
        raop_set_tcp_ports(ctx->raop, fallbackTcp);
        if (raop_start_httpd(ctx->raop, &port) < 0) {
            ALOGE("raop_start_httpd failed");
            raop_destroy(ctx->raop);
            dnssd_destroy(ctx->dnssd);
            env->DeleteGlobalRef(ctx->listenerGlobalRef);
            delete ctx;
            return 0L;
        }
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
    {
        std::lock_guard<std::mutex> guard(ctx->alacMutex);
        if (ctx->alac) {
            alac_free(ctx->alac);
            ctx->alac = nullptr;
        }
    }
    if (ctx->listenerGlobalRef) {
        env->DeleteGlobalRef(ctx->listenerGlobalRef);
        ctx->listenerGlobalRef = nullptr;
    }
    delete ctx;
}
