#include <jni.h>
#include <android/log.h>
#include <cstdint>
#include <cstring>
#include <cstdarg>
#include <cstdio>
#include <string>
#include <vector>
#include <mutex>

#include "libretro.h"
#include "filter/xbrz.h"

#define LOG_TAG "SnesDroidJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr int MAX_W = 512;
static constexpr int MAX_H = 480;
static constexpr size_t MAX_AUDIO_SAMPLES = 32768;

static std::string g_save_dir;
static bool g_core_initialized = false;
static bool g_game_loaded = false;
static enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_RGB565;

static uint32_t g_frame_buf[MAX_W * MAX_H];
static int g_frame_w = 256;
static int g_frame_h = 224;
static int g_xbrz_factor = 1;
static std::vector<uint32_t> g_xbrz_buf;

static int16_t g_audio_buf[MAX_AUDIO_SAMPLES];
static size_t g_audio_count = 0;

static uint32_t g_joypad_mask[2] = {0, 0};
static std::vector<uint8_t> g_rom_data;
static std::string g_rom_path;

static void retro_log_cb(enum retro_log_level level, const char *fmt, ...) {
    va_list args;
    va_start(args, fmt);
    int prio = (level == RETRO_LOG_ERROR) ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO;
    __android_log_vprint(prio, LOG_TAG, fmt, args);
    va_end(args);
}

static bool retro_env_cb(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            const auto *fmt = static_cast<const enum retro_pixel_format *>(data);
            if (*fmt == RETRO_PIXEL_FORMAT_RGB565 || *fmt == RETRO_PIXEL_FORMAT_XRGB8888) {
                g_pixel_format = *fmt;
                return true;
            }
            return false;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: {
            *static_cast<const char **>(data) = g_save_dir.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CAN_DUPE: {
            *static_cast<bool *>(data) = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
            auto *cb = static_cast<struct retro_log_callback *>(data);
            cb->log = retro_log_cb;
            return true;
        }
        default:
            return false;
    }
}

static void retro_video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data || width == 0 || height == 0) return;
    if (width > MAX_W) width = MAX_W;
    if (height > MAX_H) height = MAX_H;

    g_frame_w = static_cast<int>(width);
    g_frame_h = static_cast<int>(height);

    if (g_pixel_format == RETRO_PIXEL_FORMAT_RGB565) {
        const auto *src_bytes = static_cast<const uint8_t *>(data);
        for (unsigned y = 0; y < height; ++y) {
            const auto *row = reinterpret_cast<const uint16_t *>(src_bytes + y * pitch);
            uint32_t *dst = g_frame_buf + y * width;
            for (unsigned x = 0; x < width; ++x) {
                uint16_t p = row[x];
                uint32_t r = ((p >> 11) & 0x1F) * 255 / 31;
                uint32_t g = ((p >> 5) & 0x3F) * 255 / 63;
                uint32_t b = (p & 0x1F) * 255 / 31;
                dst[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        }
    } else {
        const auto *src_bytes = static_cast<const uint8_t *>(data);
        for (unsigned y = 0; y < height; ++y) {
            const auto *row = reinterpret_cast<const uint32_t *>(src_bytes + y * pitch);
            uint32_t *dst = g_frame_buf + y * width;
            for (unsigned x = 0; x < width; ++x) {
                dst[x] = 0xFF000000u | (row[x] & 0x00FFFFFFu);
            }
        }
    }
}

static void retro_audio_sample_cb(int16_t left, int16_t right) {
    if (g_audio_count + 2 <= MAX_AUDIO_SAMPLES) {
        g_audio_buf[g_audio_count++] = left;
        g_audio_buf[g_audio_count++] = right;
    }
}

static size_t retro_audio_batch_cb(const int16_t *data, size_t frames) {
    size_t samples = frames * 2;
    size_t avail = MAX_AUDIO_SAMPLES - g_audio_count;
    if (samples > avail) samples = avail;
    if (samples > 0) {
        std::memcpy(g_audio_buf + g_audio_count, data, samples * sizeof(int16_t));
        g_audio_count += samples;
    }
    return frames;
}

static void retro_input_poll_cb() {
}

static int16_t retro_input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    (void)index;
    if (port < 2 && device == RETRO_DEVICE_JOYPAD && id < 16) {
        return static_cast<int16_t>((g_joypad_mask[port] >> id) & 1u);
    }
    return 0;
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeInit(JNIEnv *env, jclass, jstring saveDir) {
    const char *dir = env->GetStringUTFChars(saveDir, nullptr);
    g_save_dir = dir ? dir : "";
    if (dir) env->ReleaseStringUTFChars(saveDir, dir);

    if (!g_core_initialized) {
        retro_set_environment(retro_env_cb);
        retro_set_video_refresh(retro_video_cb);
        retro_set_audio_sample(retro_audio_sample_cb);
        retro_set_audio_sample_batch(retro_audio_batch_cb);
        retro_set_input_poll(retro_input_poll_cb);
        retro_set_input_state(retro_input_state_cb);
        retro_init();
        g_core_initialized = true;
        LOGI("Snes9x core initialized (saveDir=%s)", g_save_dir.c_str());
    }
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeLoadRom(JNIEnv *env, jclass, jbyteArray romBytes, jstring romName) {
    if (!g_core_initialized) return JNI_FALSE;
    if (g_game_loaded) {
        retro_unload_game();
        g_game_loaded = false;
    }

    jsize len = env->GetArrayLength(romBytes);
    if (len <= 0) return JNI_FALSE;

    g_rom_data.resize(static_cast<size_t>(len));
    env->GetByteArrayRegion(romBytes, 0, len, reinterpret_cast<jbyte *>(g_rom_data.data()));

    const char *name = env->GetStringUTFChars(romName, nullptr);
    g_rom_path = g_save_dir + "/" + (name ? name : "game.sfc");
    if (name) env->ReleaseStringUTFChars(romName, name);

    struct retro_game_info info{};
    info.path = g_rom_path.c_str();
    info.data = g_rom_data.data();
    info.size = g_rom_data.size();
    info.meta = nullptr;

    g_audio_count = 0;
    if (!retro_load_game(&info)) {
        LOGE("retro_load_game failed for %s", g_rom_path.c_str());
        return JNI_FALSE;
    }

    g_game_loaded = true;
    struct retro_system_av_info av{};
    retro_get_system_av_info(&av);
    g_frame_w = static_cast<int>(av.geometry.base_width);
    g_frame_h = static_cast<int>(av.geometry.base_height);
    LOGI("ROM loaded: %s (%dx%d, %.2f fps, %.0f Hz)", g_rom_path.c_str(),
         g_frame_w, g_frame_h, av.timing.fps, av.timing.sample_rate);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeRunFrame(JNIEnv *env, jclass, jintArray outPixels, jintArray outDims) {
    if (!g_game_loaded) return 0;

    g_audio_count = 0;
    retro_run();

    int outW = g_frame_w;
    int outH = g_frame_h;
    const uint32_t *srcPtr = g_frame_buf;

    if (g_xbrz_factor >= 2 && g_xbrz_factor <= 4) {
        outW = g_frame_w * g_xbrz_factor;
        outH = g_frame_h * g_xbrz_factor;
        size_t needed = static_cast<size_t>(outW) * static_cast<size_t>(outH);
        if (g_xbrz_buf.size() < needed) {
            g_xbrz_buf.resize(needed);
        }
        xbrz::scale(static_cast<size_t>(g_xbrz_factor),
                    g_frame_buf,
                    g_xbrz_buf.data(),
                    g_frame_w,
                    g_frame_h,
                    xbrz::ColorFormat::ARGB);
        srcPtr = g_xbrz_buf.data();
    }

    int pixelCount = outW * outH;
    if (outPixels && env->GetArrayLength(outPixels) >= pixelCount) {
        env->SetIntArrayRegion(outPixels, 0, pixelCount, reinterpret_cast<const jint *>(srcPtr));
    }
    if (outDims && env->GetArrayLength(outDims) >= 2) {
        jint dims[2] = {outW, outH};
        env->SetIntArrayRegion(outDims, 0, 2, dims);
    }
    return static_cast<jint>(g_audio_count);
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeGetAudioSamples(JNIEnv *env, jclass, jshortArray outAudio) {
    if (!outAudio || g_audio_count == 0) return 0;
    jsize maxLen = env->GetArrayLength(outAudio);
    size_t toCopy = (g_audio_count < static_cast<size_t>(maxLen)) ? g_audio_count : static_cast<size_t>(maxLen);
    env->SetShortArrayRegion(outAudio, 0, static_cast<jsize>(toCopy), g_audio_buf);
    return static_cast<jint>(toCopy);
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeSetInput(JNIEnv *, jclass, jint port, jint mask) {
    if (port >= 0 && port < 2) {
        g_joypad_mask[port] = static_cast<uint32_t>(mask);
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeReset(JNIEnv *, jclass) {
    if (g_game_loaded) {
        retro_reset();
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeUnload(JNIEnv *, jclass) {
    if (g_game_loaded) {
        retro_unload_game();
        g_game_loaded = false;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeSaveState(JNIEnv *env, jclass, jstring path) {
    if (!g_game_loaded) return JNI_FALSE;
    size_t sz = retro_serialize_size();
    if (sz == 0) return JNI_FALSE;
    std::vector<uint8_t> buf(sz);
    if (!retro_serialize(buf.data(), sz)) return JNI_FALSE;
    const char *p = env->GetStringUTFChars(path, nullptr);
    FILE *f = p ? std::fopen(p, "wb") : nullptr;
    if (p) env->ReleaseStringUTFChars(path, p);
    if (!f) return JNI_FALSE;
    size_t written = std::fwrite(buf.data(), 1, sz, f);
    std::fclose(f);
    return (written == sz) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeLoadState(JNIEnv *env, jclass, jstring path) {
    if (!g_game_loaded) return JNI_FALSE;
    const char *p = env->GetStringUTFChars(path, nullptr);
    FILE *f = p ? std::fopen(p, "rb") : nullptr;
    if (p) env->ReleaseStringUTFChars(path, p);
    if (!f) return JNI_FALSE;
    std::fseek(f, 0, SEEK_END);
    long sz = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    if (sz <= 0) {
        std::fclose(f);
        return JNI_FALSE;
    }
    std::vector<uint8_t> buf(static_cast<size_t>(sz));
    size_t readBytes = std::fread(buf.data(), 1, static_cast<size_t>(sz), f);
    std::fclose(f);
    if (readBytes != static_cast<size_t>(sz)) return JNI_FALSE;
    return retro_unserialize(buf.data(), static_cast<size_t>(sz)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeGetMemorySize(JNIEnv *, jclass, jint memId) {
    if (!g_game_loaded) return 0;
    return static_cast<jint>(retro_get_memory_size(static_cast<unsigned>(memId)));
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeReadMemory(JNIEnv *env, jclass, jint memId, jint offset, jbyteArray outBuf) {
    if (!g_game_loaded || !outBuf || offset < 0) return 0;
    size_t total = retro_get_memory_size(static_cast<unsigned>(memId));
    const void *ptr = retro_get_memory_data(static_cast<unsigned>(memId));
    if (!ptr || static_cast<size_t>(offset) >= total) return 0;

    jsize reqLen = env->GetArrayLength(outBuf);
    size_t avail = total - static_cast<size_t>(offset);
    size_t toCopy = (static_cast<size_t>(reqLen) < avail) ? static_cast<size_t>(reqLen) : avail;
    if (toCopy > 0) {
        env->SetByteArrayRegion(outBuf, 0, static_cast<jsize>(toCopy),
                                reinterpret_cast<const jbyte *>(static_cast<const uint8_t *>(ptr) + offset));
    }
    return static_cast<jint>(toCopy);
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeCheatReset(JNIEnv *, jclass) {
    if (g_core_initialized) {
        retro_cheat_reset();
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeCheatSet(JNIEnv *env, jclass, jint index, jboolean enabled, jstring codeStr) {
    if (!g_game_loaded || !codeStr) return;
    const char *code = env->GetStringUTFChars(codeStr, nullptr);
    if (code) {
        retro_cheat_set(static_cast<unsigned>(index), enabled == JNI_TRUE, code);
        env->ReleaseStringUTFChars(codeStr, code);
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeSetXbrzFilter(JNIEnv *, jclass, jint factor) {
    if (factor >= 2 && factor <= 4) {
        g_xbrz_factor = factor;
    } else {
        g_xbrz_factor = 1;
    }
}

} // extern "C"
