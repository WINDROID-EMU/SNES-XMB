#pragma once

#include <cstddef>
#include <cstdint>

void mesen_init(const char *save_dir);
bool mesen_load_rom(const uint8_t *data, size_t size, const char *rom_path);
void mesen_run_frame(uint32_t *out_frame_buf, int max_w, int max_h, int *out_w, int *out_h,
                     int16_t *out_audio_buf, size_t max_audio_samples, size_t *out_audio_count);
double mesen_get_fps();
void mesen_set_input(int port, uint32_t mask);
void mesen_reset();
void mesen_unload();
bool mesen_save_state(const char *path);
bool mesen_load_state(const char *path);
size_t mesen_get_memory_size(int mem_id);
const void *mesen_get_memory_data(int mem_id);
void mesen_cheat_reset();
void mesen_cheat_set(int index, bool enabled, const char *code);
