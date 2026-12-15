#include "mesen_bridge.h"

#include <algorithm>
#include <cstring>
#include <memory>
#include <string>

#include "Core/Shared/Emulator.h"
#include "Core/Shared/EmuSettings.h"
#include "Core/Shared/SettingTypes.h"
#include "Core/Shared/SaveStateManager.h"
#include "Core/Shared/CheatManager.h"
#include "Core/Shared/MemoryType.h"
#include "Core/Shared/RenderedFrame.h"
#include "Core/Shared/Audio/SoundMixer.h"
#include "Core/Shared/Video/VideoRenderer.h"
#include "Core/Shared/Interfaces/IAudioDevice.h"
#include "Core/Shared/Interfaces/IRenderingDevice.h"
#include "Core/Shared/Interfaces/IInputProvider.h"
#include "Core/Shared/BaseControlDevice.h"
#include "Core/SNES/Input/SnesController.h"
#include "Utilities/FolderUtilities.h"
#include "Utilities/VirtualFile.h"

namespace {

// Must match SnesCore.java bitmask constants
constexpr uint32_t JNI_BTN_B      = 1u << 0;
constexpr uint32_t JNI_BTN_Y      = 1u << 1;
constexpr uint32_t JNI_BTN_SELECT = 1u << 2;
constexpr uint32_t JNI_BTN_START  = 1u << 3;
constexpr uint32_t JNI_BTN_UP     = 1u << 4;
constexpr uint32_t JNI_BTN_DOWN   = 1u << 5;
constexpr uint32_t JNI_BTN_LEFT   = 1u << 6;
constexpr uint32_t JNI_BTN_RIGHT  = 1u << 7;
constexpr uint32_t JNI_BTN_A      = 1u << 8;
constexpr uint32_t JNI_BTN_X      = 1u << 9;
constexpr uint32_t JNI_BTN_L      = 1u << 10;
constexpr uint32_t JNI_BTN_R      = 1u << 11;

uint32_t *g_target_frame_buf = nullptr;
int g_target_max_w = 512;
int g_target_max_h = 480;
int *g_target_out_w = nullptr;
int *g_target_out_h = nullptr;

int16_t *g_target_audio_buf = nullptr;
size_t g_target_max_audio = 0;
size_t *g_target_audio_count = nullptr;

uint32_t g_mesen_joypad[2] = {0, 0};

class MesenVideoDevice final : public IRenderingDevice {
public:
    void UpdateFrame(RenderedFrame &frame) override {
        if (!g_target_frame_buf || !frame.FrameBuffer || frame.Width == 0 || frame.Height == 0) {
            return;
        }
        int w = static_cast<int>(frame.Width);
        int h = static_cast<int>(frame.Height);
        if (w > g_target_max_w) w = g_target_max_w;
        if (h > g_target_max_h) h = g_target_max_h;

        const auto *src = static_cast<const uint32_t *>(frame.FrameBuffer);
        for (int y = 0; y < h; ++y) {
            const uint32_t *sRow = src + y * frame.Width;
            uint32_t *dRow = g_target_frame_buf + y * w;
            for (int x = 0; x < w; ++x) {
                dRow[x] = 0xFF000000u | (sRow[x] & 0x00FFFFFFu);
            }
        }
        if (g_target_out_w) *g_target_out_w = w;
        if (g_target_out_h) *g_target_out_h = h;
    }

    void ClearFrame() override {}
    void Render(RenderSurfaceInfo &, RenderSurfaceInfo &) override {}
    void Reset() override {}
    void SetExclusiveFullscreenMode(bool, void *) override {}
};

class MesenAudioDevice final : public IAudioDevice {
public:
    void PlayBuffer(int16_t *soundBuffer, uint32_t bufferSize, uint32_t, bool isStereo) override {
        if (!g_target_audio_buf || !g_target_audio_count || !soundBuffer || bufferSize == 0) {
            return;
        }
        size_t samples = static_cast<size_t>(bufferSize) * (isStereo ? 2u : 1u);
        size_t cur = *g_target_audio_count;
        size_t avail = (cur < g_target_max_audio) ? (g_target_max_audio - cur) : 0;
        if (samples > avail) samples = avail;
        if (samples > 0) {
            std::memcpy(g_target_audio_buf + cur, soundBuffer, samples * sizeof(int16_t));
            *g_target_audio_count = cur + samples;
        }
    }

    void Stop() override {}
    void Pause() override {}
    void ProcessEndOfFrame() override {}
    std::string GetAvailableDevices() override { return ""; }
    void SetAudioDevice(std::string) override {}
    AudioStatistics GetStatistics() override { return {}; }
};

class MesenInputProvider final : public IInputProvider {
public:
    bool SetInput(BaseControlDevice *device) override {
        if (!device || device->GetControllerType() != ControllerType::SnesController) {
            return false;
        }
        uint8_t port = device->GetPort();
        if (port >= 2) return false;

        uint32_t mask = g_mesen_joypad[port];
        if (mask & JNI_BTN_A)      device->SetBit(SnesController::Buttons::A);
        if (mask & JNI_BTN_B)      device->SetBit(SnesController::Buttons::B);
        if (mask & JNI_BTN_X)      device->SetBit(SnesController::Buttons::X);
        if (mask & JNI_BTN_Y)      device->SetBit(SnesController::Buttons::Y);
        if (mask & JNI_BTN_L)      device->SetBit(SnesController::Buttons::L);
        if (mask & JNI_BTN_R)      device->SetBit(SnesController::Buttons::R);
        if (mask & JNI_BTN_SELECT) device->SetBit(SnesController::Buttons::Select);
        if (mask & JNI_BTN_START)  device->SetBit(SnesController::Buttons::Start);
        if (mask & JNI_BTN_UP)     device->SetBit(SnesController::Buttons::Up);
        if (mask & JNI_BTN_DOWN)   device->SetBit(SnesController::Buttons::Down);
        if (mask & JNI_BTN_LEFT)   device->SetBit(SnesController::Buttons::Left);
        if (mask & JNI_BTN_RIGHT)  device->SetBit(SnesController::Buttons::Right);
        return true;
    }
};

std::unique_ptr<Emulator> g_emu;
MesenVideoDevice g_video_dev;
MesenAudioDevice g_audio_dev;
MesenInputProvider g_input_provider;
bool g_mesen_initialized = false;
bool g_mesen_loaded = false;

void ensure_mesen_init(const char *save_dir) {
    if (save_dir && save_dir[0] != '\0') {
        FolderUtilities::SetHomeFolder(save_dir);
    }
    if (!g_mesen_initialized) {
        g_emu = std::make_unique<Emulator>();
        g_emu->Initialize(false, false);

        AudioConfig audioCfg = g_emu->GetSettings()->GetAudioConfig();
        audioCfg.EnableAudio = true;
        audioCfg.SampleRate = 32040;
        audioCfg.MasterVolume = 100;
        g_emu->GetSettings()->SetAudioConfig(audioCfg);

        VideoConfig videoCfg = g_emu->GetSettings()->GetVideoConfig();
        videoCfg.VideoFilter = VideoFilterType::None;
        g_emu->GetSettings()->SetVideoConfig(videoCfg);

        SnesConfig snesCfg = g_emu->GetSettings()->GetSnesConfig();
        snesCfg.Port1.Type = ControllerType::SnesController;
        snesCfg.Port2.Type = ControllerType::SnesController;
        g_emu->GetSettings()->SetSnesConfig(snesCfg);

        g_emu->GetVideoRenderer()->RegisterRenderingDevice(&g_video_dev);
        g_emu->GetSoundMixer()->RegisterAudioDevice(&g_audio_dev);
        g_mesen_initialized = true;
    }
}

} // namespace

void mesen_init(const char *save_dir) {
    ensure_mesen_init(save_dir);
}

bool mesen_load_rom(const uint8_t *data, size_t size, const char *rom_path) {
    ensure_mesen_init(nullptr);
    if (g_mesen_loaded) {
        g_emu->Stop(false, true, true);
        g_mesen_loaded = false;
    }
    if (!data || size == 0) return false;

    std::string path = rom_path ? rom_path : "game.sfc";
    VirtualFile romFile(data, size, path);
    VirtualFile patchFile;
    if (!g_emu->LoadRom(romFile, patchFile, true, false)) {
        return false;
    }
    if (!g_emu->IsRunning()) {
        return false;
    }
    g_emu->RegisterInputProvider(&g_input_provider);
    g_mesen_loaded = true;
    return true;
}

void mesen_run_frame(uint32_t *out_frame_buf, int max_w, int max_h, int *out_w, int *out_h,
                     int16_t *out_audio_buf, size_t max_audio_samples, size_t *out_audio_count) {
    if (!g_mesen_loaded || !g_emu) return;

    g_target_frame_buf = out_frame_buf;
    g_target_max_w = max_w;
    g_target_max_h = max_h;
    g_target_out_w = out_w;
    g_target_out_h = out_h;

    g_target_audio_buf = out_audio_buf;
    g_target_max_audio = max_audio_samples;
    g_target_audio_count = out_audio_count;
    if (out_audio_count) *out_audio_count = 0;

    g_emu->RunSingleFrame();

    g_target_frame_buf = nullptr;
    g_target_out_w = nullptr;
    g_target_out_h = nullptr;
    g_target_audio_buf = nullptr;
    g_target_audio_count = nullptr;
}

double mesen_get_fps() {
    if (!g_mesen_loaded || !g_emu) return 60.0988;
    double fps = g_emu->GetFps();
    return (fps > 20.0 && fps < 120.0) ? fps : 60.0988;
}

void mesen_set_input(int port, uint32_t mask) {
    if (port >= 0 && port < 2) {
        g_mesen_joypad[port] = mask;
    }
}

void mesen_reset() {
    if (g_mesen_loaded && g_emu) {
        g_emu->Reset();
    }
}

void mesen_unload() {
    if (g_mesen_loaded && g_emu) {
        g_emu->Stop(false, true, true);
        g_mesen_loaded = false;
    }
}

bool mesen_save_state(const char *path) {
    if (!g_mesen_loaded || !g_emu || !path) return false;
    return g_emu->GetSaveStateManager()->SaveState(std::string(path), false);
}

bool mesen_load_state(const char *path) {
    if (!g_mesen_loaded || !g_emu || !path) return false;
    return g_emu->GetSaveStateManager()->LoadState(std::string(path), false);
}

size_t mesen_get_memory_size(int mem_id) {
    if (!g_mesen_loaded || !g_emu) return 0;
    MemoryType type = (mem_id == 0) ? MemoryType::SnesSaveRam : MemoryType::SnesWorkRam;
    return g_emu->GetMemory(type).Size;
}

const void *mesen_get_memory_data(int mem_id) {
    if (!g_mesen_loaded || !g_emu) return nullptr;
    MemoryType type = (mem_id == 0) ? MemoryType::SnesSaveRam : MemoryType::SnesWorkRam;
    return g_emu->GetMemory(type).Memory;
}

void mesen_cheat_reset() {
    if (g_mesen_initialized && g_emu) {
        g_emu->GetCheatManager()->ClearCheats(false);
    }
}

void mesen_cheat_set(int, bool enabled, const char *code) {
    if (!g_mesen_loaded || !g_emu || !enabled || !code || code[0] == '\0') return;
    std::string s(code);
    CheatCode cc{};
    if (s.find('-') != std::string::npos) {
        cc.Type = CheatType::SnesGameGenie;
    } else {
        cc.Type = CheatType::SnesProActionReplay;
    }
    std::snprintf(cc.Code, sizeof(cc.Code), "%s", s.c_str());
    g_emu->GetCheatManager()->AddCheat(cc);
}
