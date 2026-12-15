#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <cstdint>
#include <cstring>
#include <cstdarg>
#include <cstdio>
#include <string>
#include <vector>
#include <mutex>
#include <thread>

#include "libretro.h"
#include "filter/xbrz.h"
#include "mesen_bridge.h"

#define LOG_TAG "SnesDroidJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr int MAX_W = 512;
static constexpr int MAX_H = 480;
static constexpr size_t MAX_AUDIO_SAMPLES = 32768;

static std::string g_save_dir;
static int g_active_core = 0; // 0 = Snes9x, 1 = Mesen2
static bool g_core_initialized = false;
static bool g_game_loaded = false;
static enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_RGB565;

static uint16_t g_frame_565[MAX_W * MAX_H];
static uint32_t g_frame_buf[MAX_W * MAX_H];
static bool g_frame_is_565 = false;
static int g_frame_w = 256;
static int g_frame_h = 224;
static int g_out_w = 256;
static int g_out_h = 224;
static double g_target_fps = 60.0988;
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
        if (g_xbrz_factor <= 1) {
            g_frame_is_565 = true;
            const size_t rowBytes = static_cast<size_t>(width) * sizeof(uint16_t);
            if (pitch == rowBytes) {
                std::memcpy(g_frame_565, src_bytes, rowBytes * height);
            } else {
                for (unsigned y = 0; y < height; ++y) {
                    std::memcpy(g_frame_565 + y * width, src_bytes + y * pitch, rowBytes);
                }
            }
        } else {
            g_frame_is_565 = false;
            for (unsigned y = 0; y < height; ++y) {
                const auto *row = reinterpret_cast<const uint16_t *>(src_bytes + y * pitch);
                uint32_t *dst = g_frame_buf + y * width;
                for (unsigned x = 0; x < width; ++x) {
                    uint16_t p = row[x];
                    uint32_t r5 = (p >> 11) & 0x1Fu;
                    uint32_t g6 = (p >> 5) & 0x3Fu;
                    uint32_t b5 = p & 0x1Fu;
                    uint32_t r = (r5 << 3) | (r5 >> 2);
                    uint32_t g = (g6 << 2) | (g6 >> 4);
                    uint32_t b = (b5 << 3) | (b5 >> 2);
                    dst[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
                }
            }
        }
    } else {
        g_frame_is_565 = false;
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
Java_com_supernesdroid_SnesCore_nativeSetCore(JNIEnv *, jclass, jint coreId) {
    int target = (coreId == 1) ? 1 : 0;
    if (g_active_core != target && g_game_loaded) {
        if (g_active_core == 1) {
            mesen_unload();
        } else {
            retro_unload_game();
        }
        g_game_loaded = false;
    }
    g_active_core = target;
    if (g_active_core == 1 && !g_save_dir.empty()) {
        mesen_init(g_save_dir.c_str());
    }
    LOGI("Active SNES core set to: %s", g_active_core == 1 ? "Mesen2" : "Snes9x");
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeGetCore(JNIEnv *, jclass) {
    return static_cast<jint>(g_active_core);
}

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
    if (g_active_core == 1) {
        mesen_init(g_save_dir.c_str());
    }
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeLoadRom(JNIEnv *env, jclass, jbyteArray romBytes, jstring romName) {
    if (!g_core_initialized) return JNI_FALSE;
    if (g_game_loaded) {
        if (g_active_core == 1) {
            mesen_unload();
        } else {
            retro_unload_game();
        }
        g_game_loaded = false;
    }

    jsize len = env->GetArrayLength(romBytes);
    if (len <= 0) return JNI_FALSE;

    g_rom_data.resize(static_cast<size_t>(len));
    env->GetByteArrayRegion(romBytes, 0, len, reinterpret_cast<jbyte *>(g_rom_data.data()));

    const char *name = env->GetStringUTFChars(romName, nullptr);
    g_rom_path = g_save_dir + "/" + (name ? name : "game.sfc");
    if (name) env->ReleaseStringUTFChars(romName, name);

    g_audio_count = 0;

    if (g_active_core == 1) {
        mesen_init(g_save_dir.c_str());
        if (!mesen_load_rom(g_rom_data.data(), g_rom_data.size(), g_rom_path.c_str())) {
            LOGE("mesen_load_rom failed for %s", g_rom_path.c_str());
            return JNI_FALSE;
        }
        g_game_loaded = true;
        g_frame_is_565 = false;
        g_frame_w = 256;
        g_frame_h = 224;
        g_target_fps = mesen_get_fps();
        LOGI("Mesen2 ROM loaded: %s (%.2f fps)", g_rom_path.c_str(), g_target_fps);
        return JNI_TRUE;
    }

    struct retro_game_info info{};
    info.path = g_rom_path.c_str();
    info.data = g_rom_data.data();
    info.size = g_rom_data.size();
    info.meta = nullptr;

    if (!retro_load_game(&info)) {
        LOGE("retro_load_game failed for %s", g_rom_path.c_str());
        return JNI_FALSE;
    }

    g_game_loaded = true;
    struct retro_system_av_info av{};
    retro_get_system_av_info(&av);
    g_frame_w = static_cast<int>(av.geometry.base_width);
    g_frame_h = static_cast<int>(av.geometry.base_height);
    g_target_fps = (av.timing.fps > 20.0 && av.timing.fps < 120.0) ? av.timing.fps : 60.0988;
    LOGI("ROM loaded: %s (%dx%d, %.2f fps, %.0f Hz)", g_rom_path.c_str(),
         g_frame_w, g_frame_h, av.timing.fps, av.timing.sample_rate);
    return JNI_TRUE;
}

static const uint32_t *run_xbrz_if_needed(int &outW, int &outH) {
    outW = g_frame_w;
    outH = g_frame_h;
    if (g_xbrz_factor >= 2 && g_xbrz_factor <= 4 && !g_frame_is_565) {
        outW = g_frame_w * g_xbrz_factor;
        outH = g_frame_h * g_xbrz_factor;
        size_t needed = static_cast<size_t>(outW) * static_cast<size_t>(outH);
        if (g_xbrz_buf.size() < needed) {
            g_xbrz_buf.resize(needed);
        }
        if (g_xbrz_factor >= 3 && g_frame_h >= 64) {
            int mid = g_frame_h / 2;
            std::thread worker([&]() {
                xbrz::scale(static_cast<size_t>(g_xbrz_factor),
                            g_frame_buf,
                            g_xbrz_buf.data(),
                            g_frame_w,
                            g_frame_h,
                            xbrz::ColorFormat::ARGB,
                            xbrz::ScalerCfg(),
                            0, mid);
            });
            xbrz::scale(static_cast<size_t>(g_xbrz_factor),
                        g_frame_buf,
                        g_xbrz_buf.data(),
                        g_frame_w,
                        g_frame_h,
                        xbrz::ColorFormat::ARGB,
                        xbrz::ScalerCfg(),
                        mid, g_frame_h);
            worker.join();
        } else {
            xbrz::scale(static_cast<size_t>(g_xbrz_factor),
                        g_frame_buf,
                        g_xbrz_buf.data(),
                        g_frame_w,
                        g_frame_h,
                        xbrz::ColorFormat::ARGB);
        }
        return g_xbrz_buf.data();
    }
    return g_frame_buf;
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeRunFrameStep(JNIEnv *env, jclass, jintArray outDims) {
    if (!g_game_loaded) return 0;

    g_audio_count = 0;
    if (g_active_core == 1) {
        g_frame_is_565 = false;
        mesen_run_frame(g_frame_buf, MAX_W, MAX_H, &g_frame_w, &g_frame_h,
                        g_audio_buf, MAX_AUDIO_SAMPLES, &g_audio_count);
    } else {
        retro_run();
    }

    int outW = g_frame_w;
    int outH = g_frame_h;
    run_xbrz_if_needed(outW, outH);
    g_out_w = outW;
    g_out_h = outH;

    if (outDims && env->GetArrayLength(outDims) >= 2) {
        jint dims[2] = {outW, outH};
        env->SetIntArrayRegion(outDims, 0, 2, dims);
    }
    return static_cast<jint>(g_audio_count);
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeIsRgb565(JNIEnv *, jclass) {
    return g_frame_is_565 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdouble JNICALL
Java_com_supernesdroid_SnesCore_nativeGetTargetFps(JNIEnv *, jclass) {
    return static_cast<jdouble>(g_target_fps);
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeCopyFrameToBitmap(JNIEnv *env, jclass, jobject outBitmap) {
    if (!outBitmap || g_out_w <= 0 || g_out_h <= 0) return JNI_FALSE;

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, outBitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (static_cast<int>(info.width) != g_out_w || static_cast<int>(info.height) != g_out_h) {
        return JNI_FALSE;
    }

    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, outBitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) {
        return JNI_FALSE;
    }

    if (g_frame_is_565 && info.format == ANDROID_BITMAP_FORMAT_RGB_565) {
        const size_t rowBytes = static_cast<size_t>(g_out_w) * sizeof(uint16_t);
        auto *dstBytes = static_cast<uint8_t *>(pixels);
        if (info.stride == rowBytes) {
            std::memcpy(dstBytes, g_frame_565, rowBytes * static_cast<size_t>(g_out_h));
        } else {
            for (int y = 0; y < g_out_h; ++y) {
                std::memcpy(dstBytes + y * info.stride, g_frame_565 + y * g_out_w, rowBytes);
            }
        }
    } else if (info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        const uint32_t *src = (g_xbrz_factor >= 2 && g_xbrz_factor <= 4 && !g_frame_is_565)
                                  ? g_xbrz_buf.data()
                                  : g_frame_buf;
        auto *dstBytes = static_cast<uint8_t *>(pixels);
        if (g_frame_is_565) {
            for (int y = 0; y < g_out_h; ++y) {
                const uint16_t *sRow = g_frame_565 + y * g_out_w;
                auto *dRow = reinterpret_cast<uint32_t *>(dstBytes + y * info.stride);
                for (int x = 0; x < g_out_w; ++x) {
                    uint16_t p = sRow[x];
                    uint32_t r5 = (p >> 11) & 0x1Fu;
                    uint32_t g6 = (p >> 5) & 0x3Fu;
                    uint32_t b5 = p & 0x1Fu;
                    uint32_t r = (r5 << 3) | (r5 >> 2);
                    uint32_t g = (g6 << 2) | (g6 >> 4);
                    uint32_t b = (b5 << 3) | (b5 >> 2);
                    dRow[x] = 0xFF000000u | (b << 16) | (g << 8) | r;
                }
            }
        } else {
            for (int y = 0; y < g_out_h; ++y) {
                const uint32_t *sRow = src + y * g_out_w;
                auto *dRow = reinterpret_cast<uint32_t *>(dstBytes + y * info.stride);
                for (int x = 0; x < g_out_w; ++x) {
                    uint32_t c = sRow[x];
                    dRow[x] = (c & 0xFF00FF00u) | ((c & 0x00FF0000u) >> 16) | ((c & 0x000000FFu) << 16);
                }
            }
        }
    }

    AndroidBitmap_unlockPixels(env, outBitmap);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeRunFrame(JNIEnv *env, jclass, jintArray outPixels, jintArray outDims) {
    if (!g_game_loaded) return 0;

    g_audio_count = 0;
    if (g_active_core == 1) {
        g_frame_is_565 = false;
        mesen_run_frame(g_frame_buf, MAX_W, MAX_H, &g_frame_w, &g_frame_h,
                        g_audio_buf, MAX_AUDIO_SAMPLES, &g_audio_count);
    } else {
        retro_run();
    }

    int outW = g_frame_w;
    int outH = g_frame_h;
    const uint32_t *srcPtr = run_xbrz_if_needed(outW, outH);
    if (g_frame_is_565) {
        int total = g_frame_w * g_frame_h;
        for (int i = 0; i < total; ++i) {
            uint16_t p = g_frame_565[i];
            uint32_t r5 = (p >> 11) & 0x1Fu;
            uint32_t g6 = (p >> 5) & 0x3Fu;
            uint32_t b5 = p & 0x1Fu;
            uint32_t r = (r5 << 3) | (r5 >> 2);
            uint32_t g = (g6 << 2) | (g6 >> 4);
            uint32_t b = (b5 << 3) | (b5 >> 2);
            g_frame_buf[i] = 0xFF000000u | (r << 16) | (g << 8) | b;
        }
        srcPtr = g_frame_buf;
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
        mesen_set_input(port, static_cast<uint32_t>(mask));
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeReset(JNIEnv *, jclass) {
    if (g_game_loaded) {
        if (g_active_core == 1) {
            mesen_reset();
        } else {
            retro_reset();
        }
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeUnload(JNIEnv *, jclass) {
    if (g_game_loaded) {
        if (g_active_core == 1) {
            mesen_unload();
        } else {
            retro_unload_game();
        }
        g_game_loaded = false;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_supernesdroid_SnesCore_nativeSaveState(JNIEnv *env, jclass, jstring path) {
    if (!g_game_loaded) return JNI_FALSE;
    if (g_active_core == 1) {
        const char *p = env->GetStringUTFChars(path, nullptr);
        bool ok = p && mesen_save_state(p);
        if (p) env->ReleaseStringUTFChars(path, p);
        return ok ? JNI_TRUE : JNI_FALSE;
    }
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
    if (g_active_core == 1) {
        const char *p = env->GetStringUTFChars(path, nullptr);
        bool ok = p && mesen_load_state(p);
        if (p) env->ReleaseStringUTFChars(path, p);
        return ok ? JNI_TRUE : JNI_FALSE;
    }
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
    if (g_active_core == 1) {
        return static_cast<jint>(mesen_get_memory_size(memId));
    }
    return static_cast<jint>(retro_get_memory_size(static_cast<unsigned>(memId)));
}

JNIEXPORT jint JNICALL
Java_com_supernesdroid_SnesCore_nativeReadMemory(JNIEnv *env, jclass, jint memId, jint offset, jbyteArray outBuf) {
    if (!g_game_loaded || !outBuf || offset < 0) return 0;
    size_t total = (g_active_core == 1)
                       ? mesen_get_memory_size(memId)
                       : retro_get_memory_size(static_cast<unsigned>(memId));
    const void *ptr = (g_active_core == 1)
                          ? mesen_get_memory_data(memId)
                          : retro_get_memory_data(static_cast<unsigned>(memId));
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
    if (g_active_core == 1) {
        mesen_cheat_reset();
    } else if (g_core_initialized) {
        retro_cheat_reset();
    }
}

JNIEXPORT void JNICALL
Java_com_supernesdroid_SnesCore_nativeCheatSet(JNIEnv *env, jclass, jint index, jboolean enabled, jstring codeStr) {
    if (!g_game_loaded || !codeStr) return;
    const char *code = env->GetStringUTFChars(codeStr, nullptr);
    if (code) {
        if (g_active_core == 1) {
            mesen_cheat_set(index, enabled == JNI_TRUE, code);
        } else {
            retro_cheat_set(static_cast<unsigned>(index), enabled == JNI_TRUE, code);
        }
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
