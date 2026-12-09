#ifndef RETRO_DSP_H
#define RETRO_DSP_H

#include <stdint.h>
#include <stddef.h>

#define RAW_FMT_PCM_16        1
#define RAW_FMT_PCM_24_PACKED 2
#define RAW_FMT_PCM_32        3
#define RAW_FMT_PCM_FLOAT     4

/* Shared 64-bit math utilities */
uint64_t retro_udiv64(uint64_t num, uint64_t den);

/* Shared multi-stage resampler + TPDF dither -> 16-bit stereo PCM */
typedef struct {
    uint32_t out_rate;

    int32_t dec1_hist_l[7];
    int32_t dec1_hist_r[7];
    int dec1_phase;
    int32_t dec2_hist_l[7];
    int32_t dec2_hist_r[7];
    int dec2_phase;

    int32_t res_hist_l[4];
    int32_t res_hist_r[4];
    int res_hist_valid;
    uint64_t res_phase_q32;
    uint32_t res_eff_rate;

    int16_t *stage_pcm;
    uint32_t stage_cap;
    uint32_t stage_head;
    uint32_t stage_count;

    uint32_t rng;
} RetroResampler;

void retro_resampler_init(RetroResampler *r, uint32_t out_rate);
void retro_resampler_destroy(RetroResampler *r);
void retro_resampler_reset(RetroResampler *r);
void retro_resampler_set_out_rate(RetroResampler *r, uint32_t out_rate);
int retro_resampler_ensure_space(RetroResampler *r, uint32_t extra_frames);
void retro_resampler_push_frame_q29(RetroResampler *r, int32_t l, int32_t r_ch, uint32_t src_rate, int do_dither);
void retro_resampler_push_s16_direct(RetroResampler *r, int16_t l, int16_t r_ch);
uint32_t retro_resampler_drain_s16(RetroResampler *r, int16_t *dst, uint32_t max_frames);

/* 64-bit double-precision RBJ 3-band Tone + ReplayGain + TPDF Dither DSP */
typedef struct {
    double b0, b1, b2, a1, a2;
    double z1[2], z2[2];
    int active;
} RetroBiquad;

typedef struct {
    int sample_rate;
    int bass_db;
    int mid_db;
    int treble_db;
    double rg_linear_gain;

    double current_gain;
    double target_gain;
    double gain_step;
    int gain_ramp_rem;
    int gain_initialized;

    RetroBiquad bass;
    RetroBiquad mid;
    RetroBiquad treble;

    uint32_t rng;
} RetroDsp;

void retro_dsp_init(RetroDsp *d);
void retro_dsp_reset(RetroDsp *d);
void retro_dsp_configure(RetroDsp *d, int sample_rate, float rg_gain, int bass_db, int mid_db, int treble_db);
void retro_dsp_process_bytes(RetroDsp *d, uint8_t *buf, uint32_t stereo_frames, int pcm_format);
void retro_dsp_process_shorts(RetroDsp *d, int16_t *buf, uint32_t stereo_frames);

/* Unified JNI decoder handle wrapper for retrowav.c / retrodsd.c */
typedef struct {
    int kind; /* 1 = WAV/AIFF, 2 = DSD */
    void *impl;
} RetroAudioHandle;

void *dsd_open(const char *path);
void dsd_close(void *impl);
void dsd_set_output_config(void *impl, int raw_mode, uint32_t out_sample_rate);
uint32_t dsd_get_sample_rate(void *impl);
uint32_t dsd_get_bits_per_sample(void *impl);
uint32_t dsd_get_channels(void *impl);
uint64_t dsd_get_total_samples(void *impl);
uint64_t dsd_get_current_sample(void *impl);
int dsd_read_pcm(void *impl, int16_t *out_stereo, int max_frames);
int dsd_read_native_pcm(void *impl, uint8_t *out_bytes, int max_frames, int out_format);
int dsd_seek_sample(void *impl, uint64_t target_sample);

#endif /* RETRO_DSP_H */
