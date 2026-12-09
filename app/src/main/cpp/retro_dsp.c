#include "retro_dsp.h"

#include <jni.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

uint64_t retro_udiv64(uint64_t num, uint64_t den) {
    if (den == 0 || num < den) return 0;
    uint64_t q = 0;
    uint64_t r = 0;
    for (int i = 63; i >= 0; i--) {
        r = (r << 1) | ((num >> i) & 1ULL);
        if (r >= den) {
            r -= den;
            q |= (1ULL << i);
        }
    }
    return q;
}

/* ---------------- Shared Multi-Stage Resampler ---------------- */

static inline int32_t halfband_7tap(const int32_t *h) {
    int64_t acc = -(int64_t)h[0] + 9LL * (int64_t)h[2] + 16LL * (int64_t)h[3]
                  + 9LL * (int64_t)h[4] - (int64_t)h[6];
    return (int32_t)(acc >> 5);
}

static inline int16_t dither_q29_to_s16(RetroResampler *r, int32_t v, int enable_dither) {
    if (enable_dither) {
        uint32_t x = r->rng;
        x ^= x << 13; x ^= x >> 17; x ^= x << 5;
        int32_t r1 = (int32_t)(x & 0x3FFF) - 0x2000;
        x ^= x << 13; x ^= x >> 17; x ^= x << 5;
        int32_t r2 = (int32_t)(x & 0x3FFF) - 0x2000;
        r->rng = x;
        int64_t dithered = (int64_t)v + (int64_t)r1 + (int64_t)r2 + 8192;
        int32_t q = (int32_t)(dithered >> 14);
        if (q > 32767) return 32767;
        if (q < -32768) return -32768;
        return (int16_t)q;
    } else {
        int32_t q = v >> 14;
        if (q > 32767) return 32767;
        if (q < -32768) return -32768;
        return (int16_t)q;
    }
}

void retro_resampler_init(RetroResampler *r, uint32_t out_rate) {
    memset(r, 0, sizeof(*r));
    r->out_rate = out_rate > 0 ? out_rate : 44100u;
    r->rng = 0x12345678u;
}

void retro_resampler_destroy(RetroResampler *r) {
    free(r->stage_pcm);
    r->stage_pcm = NULL;
    r->stage_cap = 0;
    r->stage_head = 0;
    r->stage_count = 0;
}

void retro_resampler_reset(RetroResampler *r) {
    memset(r->dec1_hist_l, 0, sizeof(r->dec1_hist_l));
    memset(r->dec1_hist_r, 0, sizeof(r->dec1_hist_r));
    r->dec1_phase = 0;
    memset(r->dec2_hist_l, 0, sizeof(r->dec2_hist_l));
    memset(r->dec2_hist_r, 0, sizeof(r->dec2_hist_r));
    r->dec2_phase = 0;
    memset(r->res_hist_l, 0, sizeof(r->res_hist_l));
    memset(r->res_hist_r, 0, sizeof(r->res_hist_r));
    r->res_hist_valid = 0;
    r->res_phase_q32 = 0;
    r->res_eff_rate = 0;
    r->stage_head = 0;
    r->stage_count = 0;
}

void retro_resampler_set_out_rate(RetroResampler *r, uint32_t out_rate) {
    uint32_t nr = out_rate > 0 ? out_rate : 44100u;
    if (r->out_rate != nr) {
        r->out_rate = nr;
        retro_resampler_reset(r);
    }
}

int retro_resampler_ensure_space(RetroResampler *r, uint32_t extra_frames) {
    if (r->stage_head + r->stage_count + extra_frames <= r->stage_cap) return 1;
    if (r->stage_head > 0 && r->stage_count > 0) {
        memmove(r->stage_pcm, r->stage_pcm + r->stage_head * 2, (size_t)r->stage_count * 4);
    }
    r->stage_head = 0;
    if (r->stage_count + extra_frames <= r->stage_cap) return 1;
    uint32_t need = r->stage_count + extra_frames + 1024;
    int16_t *p = (int16_t *)realloc(r->stage_pcm, (size_t)need * 2 * sizeof(int16_t));
    if (!p) return 0;
    r->stage_pcm = p;
    r->stage_cap = need;
    return 1;
}

void retro_resampler_push_s16_direct(RetroResampler *r, int16_t l, int16_t r_ch) {
    if (!retro_resampler_ensure_space(r, 1)) return;
    uint32_t idx = (r->stage_head + r->stage_count) * 2;
    r->stage_pcm[idx] = l;
    r->stage_pcm[idx + 1] = r_ch;
    r->stage_count++;
}

static void push_cubic_sample(RetroResampler *r, int32_t l, int32_t r_ch, uint32_t eff_rate, int do_dither) {
    if (eff_rate == r->out_rate) {
        retro_resampler_push_s16_direct(
                r,
                dither_q29_to_s16(r, l, do_dither),
                dither_q29_to_s16(r, r_ch, do_dither));
        return;
    }

    if (r->res_eff_rate != eff_rate) {
        r->res_eff_rate = eff_rate;
        r->res_hist_valid = 0;
        r->res_phase_q32 = 0;
    }

    if (r->res_hist_valid == 0) {
        for (int i = 0; i < 4; i++) {
            r->res_hist_l[i] = l;
            r->res_hist_r[i] = r_ch;
        }
        r->res_hist_valid = 1;
    } else {
        r->res_hist_l[0] = r->res_hist_l[1];
        r->res_hist_l[1] = r->res_hist_l[2];
        r->res_hist_l[2] = r->res_hist_l[3];
        r->res_hist_l[3] = l;

        r->res_hist_r[0] = r->res_hist_r[1];
        r->res_hist_r[1] = r->res_hist_r[2];
        r->res_hist_r[2] = r->res_hist_r[3];
        r->res_hist_r[3] = r_ch;
    }

    uint64_t step_q32 = retro_udiv64(((uint64_t)eff_rate) << 32, r->out_rate);
    while (r->res_phase_q32 < (1ULL << 32)) {
        int64_t t = (int64_t)(r->res_phase_q32 >> 17);
        int64_t t2 = (t * t) >> 15;
        int64_t t3 = (t2 * t) >> 15;

        int64_t ym1_l = r->res_hist_l[0], y0_l = r->res_hist_l[1], y1_l = r->res_hist_l[2], y2_l = r->res_hist_l[3];
        int64_t c0_l = y0_l;
        int64_t c1_l = (y1_l - ym1_l) >> 1;
        int64_t c2_l = ym1_l - ((5 * y0_l) >> 1) + (2 * y1_l) - (y2_l >> 1);
        int64_t c3_l = ((y2_l - ym1_l) >> 1) + ((3 * (y0_l - y1_l)) >> 1);
        int32_t out_l = (int32_t)(c0_l + ((c1_l * t + c2_l * t2 + c3_l * t3) >> 15));

        int64_t ym1_r = r->res_hist_r[0], y0_r = r->res_hist_r[1], y1_r = r->res_hist_r[2], y2_r = r->res_hist_r[3];
        int64_t c0_r = y0_r;
        int64_t c1_r = (y1_r - ym1_r) >> 1;
        int64_t c2_r = ym1_r - ((5 * y0_r) >> 1) + (2 * y1_r) - (y2_r >> 1);
        int64_t c3_r = ((y2_r - ym1_r) >> 1) + ((3 * (y0_r - y1_r)) >> 1);
        int32_t out_r = (int32_t)(c0_r + ((c1_r * t + c2_r * t2 + c3_r * t3) >> 15));

        retro_resampler_push_s16_direct(
                r,
                dither_q29_to_s16(r, out_l, do_dither),
                dither_q29_to_s16(r, out_r, do_dither));
        r->res_phase_q32 += step_q32;
    }
    r->res_phase_q32 -= (1ULL << 32);
}

void retro_resampler_push_frame_q29(RetroResampler *r, int32_t l, int32_t r_ch, uint32_t src_rate, int do_dither) {
    if (src_rate == 0) return;
    int dec_stages = 0;
    uint32_t eff_rate = src_rate;
    uint64_t r25 = (uint64_t)r->out_rate * 25ULL;
    uint64_t r135 = (uint64_t)r->out_rate * 135ULL;
    if ((uint64_t)eff_rate * 10ULL > r25) {
        dec_stages = 2;
        eff_rate >>= 2;
    } else if ((uint64_t)eff_rate * 100ULL > r135) {
        dec_stages = 1;
        eff_rate >>= 1;
    }

    if (dec_stages == 0) {
        push_cubic_sample(r, l, r_ch, eff_rate, do_dither);
        return;
    }

    memmove(r->dec1_hist_l, r->dec1_hist_l + 1, 6 * sizeof(int32_t));
    memmove(r->dec1_hist_r, r->dec1_hist_r + 1, 6 * sizeof(int32_t));
    r->dec1_hist_l[6] = l;
    r->dec1_hist_r[6] = r_ch;
    r->dec1_phase ^= 1;
    if (r->dec1_phase == 0) {
        int32_t dl = halfband_7tap(r->dec1_hist_l);
        int32_t dr = halfband_7tap(r->dec1_hist_r);
        if (dec_stages == 1) {
            push_cubic_sample(r, dl, dr, eff_rate, do_dither);
        } else {
            memmove(r->dec2_hist_l, r->dec2_hist_l + 1, 6 * sizeof(int32_t));
            memmove(r->dec2_hist_r, r->dec2_hist_r + 1, 6 * sizeof(int32_t));
            r->dec2_hist_l[6] = dl;
            r->dec2_hist_r[6] = dr;
            r->dec2_phase ^= 1;
            if (r->dec2_phase == 0) {
                int32_t d2l = halfband_7tap(r->dec2_hist_l);
                int32_t d2r = halfband_7tap(r->dec2_hist_r);
                push_cubic_sample(r, d2l, d2r, eff_rate, do_dither);
            }
        }
    }
}

uint32_t retro_resampler_drain_s16(RetroResampler *r, int16_t *dst, uint32_t max_frames) {
    if (!r || !dst || max_frames == 0 || r->stage_count == 0) return 0;
    uint32_t take = r->stage_count < max_frames ? r->stage_count : max_frames;
    memcpy(dst, r->stage_pcm + r->stage_head * 2, (size_t)take * 4);
    r->stage_head += take;
    r->stage_count -= take;
    if (r->stage_count == 0) r->stage_head = 0;
    return take;
}

/* ---------------- 64-bit Double RBJ 3-Band Tone + ReplayGain DSP ---------------- */

static void biquad_set_identity(RetroBiquad *b) {
    b->b0 = 1.0;
    b->b1 = 0.0;
    b->b2 = 0.0;
    b->a1 = 0.0;
    b->a2 = 0.0;
    b->active = 0;
}

static void biquad_reset(RetroBiquad *b) {
    b->z1[0] = 0.0;
    b->z1[1] = 0.0;
    b->z2[0] = 0.0;
    b->z2[1] = 0.0;
}

static void biquad_set_low_shelf(RetroBiquad *b, double fs, double f0, double db_gain, double slope) {
    if (db_gain == 0.0 || fs <= 0.0) {
        biquad_set_identity(b);
        return;
    }
    double A = pow(10.0, db_gain / 40.0);
    double w0 = 2.0 * M_PI * f0 / fs;
    double cosw0 = cos(w0);
    double sinw0 = sin(w0);
    double alpha = (sinw0 / 2.0) * sqrt((A + 1.0 / A) * (1.0 / slope - 1.0) + 2.0);
    double beta = 2.0 * sqrt(A) * alpha;

    double a0 = (A + 1.0) + (A - 1.0) * cosw0 + beta;
    b->b0 = (A * ((A + 1.0) - (A - 1.0) * cosw0 + beta)) / a0;
    b->b1 = (2.0 * A * ((A - 1.0) - (A + 1.0) * cosw0)) / a0;
    b->b2 = (A * ((A + 1.0) - (A - 1.0) * cosw0 - beta)) / a0;
    b->a1 = (-2.0 * ((A - 1.0) + (A + 1.0) * cosw0)) / a0;
    b->a2 = ((A + 1.0) + (A - 1.0) * cosw0 - beta) / a0;
    b->active = 1;
}

static void biquad_set_peaking(RetroBiquad *b, double fs, double f0, double db_gain, double q) {
    if (db_gain == 0.0 || fs <= 0.0) {
        biquad_set_identity(b);
        return;
    }
    double A = pow(10.0, db_gain / 40.0);
    double w0 = 2.0 * M_PI * f0 / fs;
    double cosw0 = cos(w0);
    double sinw0 = sin(w0);
    double alpha = sinw0 / (2.0 * q);

    double a0 = 1.0 + alpha / A;
    b->b0 = (1.0 + alpha * A) / a0;
    b->b1 = (-2.0 * cosw0) / a0;
    b->b2 = (1.0 - alpha * A) / a0;
    b->a1 = (-2.0 * cosw0) / a0;
    b->a2 = (1.0 - alpha / A) / a0;
    b->active = 1;
}

static void biquad_set_high_shelf(RetroBiquad *b, double fs, double f0, double db_gain, double slope) {
    if (db_gain == 0.0 || fs <= 0.0) {
        biquad_set_identity(b);
        return;
    }
    double A = pow(10.0, db_gain / 40.0);
    double w0 = 2.0 * M_PI * f0 / fs;
    double cosw0 = cos(w0);
    double sinw0 = sin(w0);
    double alpha = (sinw0 / 2.0) * sqrt((A + 1.0 / A) * (1.0 / slope - 1.0) + 2.0);
    double beta = 2.0 * sqrt(A) * alpha;

    double a0 = (A + 1.0) - (A - 1.0) * cosw0 + beta;
    b->b0 = (A * ((A + 1.0) + (A - 1.0) * cosw0 + beta)) / a0;
    b->b1 = (-2.0 * A * ((A - 1.0) + (A + 1.0) * cosw0)) / a0;
    b->b2 = (A * ((A + 1.0) + (A - 1.0) * cosw0 - beta)) / a0;
    b->a1 = (2.0 * ((A - 1.0) - (A + 1.0) * cosw0)) / a0;
    b->a2 = ((A + 1.0) - (A - 1.0) * cosw0 - beta) / a0;
    b->active = 1;
}

static inline double biquad_step(RetroBiquad *b, int ch, double x) {
    if (!b->active) return x;
    double y = b->b0 * x + b->z1[ch];
    b->z1[ch] = b->b1 * x - b->a1 * y + b->z2[ch];
    b->z2[ch] = b->b2 * x - b->a2 * y;
    return y;
}

static inline double soft_clip(double x) {
    double ax = fabs(x);
    if (ax <= 0.98) return x;
    return copysign(0.98 + 0.02 * tanh((ax - 0.98) / 0.02), x);
}

static inline double tpdf_noise(RetroDsp *d) {
    uint32_t x = d->rng;
    x ^= x << 13; x ^= x >> 17; x ^= x << 5;
    double r1 = (double)((int32_t)(x & 0xFFFF) - 32768) / 32768.0;
    x ^= x << 13; x ^= x >> 17; x ^= x << 5;
    double r2 = (double)((int32_t)(x & 0xFFFF) - 32768) / 32768.0;
    d->rng = x;
    return (r1 + r2) * 0.5;
}

static int clamp_db(int db) {
    if (db < -6) return -6;
    if (db > 6) return 6;
    return db;
}

void retro_dsp_init(RetroDsp *d) {
    memset(d, 0, sizeof(*d));
    d->rg_linear_gain = 1.0;
    d->current_gain = 1.0;
    d->target_gain = 1.0;
    d->rng = 0x9E3779B9u;
    biquad_set_identity(&d->bass);
    biquad_set_identity(&d->mid);
    biquad_set_identity(&d->treble);
}

void retro_dsp_reset(RetroDsp *d) {
    biquad_reset(&d->bass);
    biquad_reset(&d->mid);
    biquad_reset(&d->treble);
    d->gain_initialized = 0;
    d->gain_ramp_rem = 0;
}

void retro_dsp_configure(RetroDsp *d, int sample_rate, float rg_gain, int bass_db, int mid_db, int treble_db) {
    if (!d) return;
    int sr = sample_rate > 0 ? sample_rate : 44100;
    int b = clamp_db(bass_db);
    int m = clamp_db(mid_db);
    int t = clamp_db(treble_db);
    double rg = (double)rg_gain;
    if (!(rg > 0.0 && rg < 16.0)) rg = 1.0;

    int sr_changed = (d->sample_rate != sr);
    int eq_changed = sr_changed || (d->bass_db != b) || (d->mid_db != m) || (d->treble_db != t);

    if (sr_changed) {
        biquad_reset(&d->bass);
        biquad_reset(&d->mid);
        biquad_reset(&d->treble);
    }

    if (eq_changed) {
        d->sample_rate = sr;
        d->bass_db = b;
        d->mid_db = m;
        d->treble_db = t;

        double fs = (double)sr;
        double f_bass = fmin(100.0, fs * 0.10);
        double f_mid = fmin(1000.0, fs * 0.25);
        double f_treble = fmin(9000.0, fs * 0.40);

        biquad_set_low_shelf(&d->bass, fs, f_bass, (double)b, 0.85);
        biquad_set_peaking(&d->mid, fs, f_mid, (double)m, 0.70);
        biquad_set_high_shelf(&d->treble, fs, f_treble, (double)t, 0.85);
    }

    int max_boost = b;
    if (m > max_boost) max_boost = m;
    if (t > max_boost) max_boost = t;
    if (max_boost < 0) max_boost = 0;

    double preamp = pow(10.0, -(double)max_boost / 20.0);
    double new_target = rg * preamp;

    d->rg_linear_gain = rg;
    if (!d->gain_initialized) {
        d->current_gain = new_target;
        d->target_gain = new_target;
        d->gain_step = 0.0;
        d->gain_ramp_rem = 0;
        d->gain_initialized = 1;
    } else if (fabs(new_target - d->target_gain) > 1e-6) {
        d->target_gain = new_target;
        d->gain_ramp_rem = 256;
        d->gain_step = (new_target - d->current_gain) / 256.0;
    }
}

static inline double dsp_process_sample(RetroDsp *d, int ch, double x, double gain) {
    double v = x * gain;
    v = biquad_step(&d->bass, ch, v);
    v = biquad_step(&d->mid, ch, v);
    v = biquad_step(&d->treble, ch, v);
    return soft_clip(v);
}

static inline double next_gain(RetroDsp *d) {
    if (d->gain_ramp_rem > 0) {
        d->current_gain += d->gain_step;
        d->gain_ramp_rem--;
        if (d->gain_ramp_rem == 0) {
            d->current_gain = d->target_gain;
        }
    }
    return d->current_gain;
}

void retro_dsp_process_shorts(RetroDsp *d, int16_t *buf, uint32_t stereo_frames) {
    if (!d || !buf || stereo_frames == 0) return;
    for (uint32_t i = 0; i < stereo_frames; i++) {
        double g = next_gain(d);
        double xl = (double)buf[i * 2] / 32768.0;
        double xr = (double)buf[i * 2 + 1] / 32768.0;

        double yl = dsp_process_sample(d, 0, xl, g) * 32768.0 + tpdf_noise(d);
        double yr = dsp_process_sample(d, 1, xr, g) * 32768.0 + tpdf_noise(d);

        long ql = lrint(yl);
        long qr = lrint(yr);
        if (ql > 32767) ql = 32767; else if (ql < -32768) ql = -32768;
        if (qr > 32767) qr = 32767; else if (qr < -32768) qr = -32768;
        buf[i * 2] = (int16_t)ql;
        buf[i * 2 + 1] = (int16_t)qr;
    }
}

void retro_dsp_process_bytes(RetroDsp *d, uint8_t *buf, uint32_t stereo_frames, int pcm_format) {
    if (!d || !buf || stereo_frames == 0) return;

    if (pcm_format == RAW_FMT_PCM_16) {
        uint8_t *p = buf;
        for (uint32_t i = 0; i < stereo_frames; i++) {
            double g = next_gain(d);
            int16_t sl = (int16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
            int16_t sr = (int16_t)((uint16_t)p[2] | ((uint16_t)p[3] << 8));

            double yl = dsp_process_sample(d, 0, (double)sl / 32768.0, g) * 32768.0 + tpdf_noise(d);
            double yr = dsp_process_sample(d, 1, (double)sr / 32768.0, g) * 32768.0 + tpdf_noise(d);

            long ql = lrint(yl);
            long qr = lrint(yr);
            if (ql > 32767) ql = 32767; else if (ql < -32768) ql = -32768;
            if (qr > 32767) qr = 32767; else if (qr < -32768) qr = -32768;
            uint16_t ul = (uint16_t)(int16_t)ql;
            uint16_t ur = (uint16_t)(int16_t)qr;
            p[0] = (uint8_t)(ul & 0xFF);
            p[1] = (uint8_t)((ul >> 8) & 0xFF);
            p[2] = (uint8_t)(ur & 0xFF);
            p[3] = (uint8_t)((ur >> 8) & 0xFF);
            p += 4;
        }
    } else if (pcm_format == RAW_FMT_PCM_24_PACKED) {
        uint8_t *p = buf;
        for (uint32_t i = 0; i < stereo_frames; i++) {
            double g = next_gain(d);
            uint32_t raw_l = (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16);
            if (raw_l & 0x800000u) raw_l |= 0xFF000000u;
            uint32_t raw_r = (uint32_t)p[3] | ((uint32_t)p[4] << 8) | ((uint32_t)p[5] << 16);
            if (raw_r & 0x800000u) raw_r |= 0xFF000000u;

            double yl = dsp_process_sample(d, 0, (double)(int32_t)raw_l / 8388608.0, g) * 8388608.0 + tpdf_noise(d);
            double yr = dsp_process_sample(d, 1, (double)(int32_t)raw_r / 8388608.0, g) * 8388608.0 + tpdf_noise(d);

            long long ql = llrint(yl);
            long long qr = llrint(yr);
            if (ql > 8388607LL) ql = 8388607LL; else if (ql < -8388608LL) ql = -8388608LL;
            if (qr > 8388607LL) qr = 8388607LL; else if (qr < -8388608LL) qr = -8388608LL;
            uint32_t ul = (uint32_t)(int32_t)ql;
            uint32_t ur = (uint32_t)(int32_t)qr;
            p[0] = (uint8_t)(ul & 0xFF);
            p[1] = (uint8_t)((ul >> 8) & 0xFF);
            p[2] = (uint8_t)((ul >> 16) & 0xFF);
            p[3] = (uint8_t)(ur & 0xFF);
            p[4] = (uint8_t)((ur >> 8) & 0xFF);
            p[5] = (uint8_t)((ur >> 16) & 0xFF);
            p += 6;
        }
    } else if (pcm_format == RAW_FMT_PCM_32) {
        uint8_t *p = buf;
        for (uint32_t i = 0; i < stereo_frames; i++) {
            double g = next_gain(d);
            uint32_t raw_l = (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
            uint32_t raw_r = (uint32_t)p[4] | ((uint32_t)p[5] << 8) | ((uint32_t)p[6] << 16) | ((uint32_t)p[7] << 24);

            double yl = dsp_process_sample(d, 0, (double)(int32_t)raw_l / 2147483648.0, g) * 2147483648.0;
            double yr = dsp_process_sample(d, 1, (double)(int32_t)raw_r / 2147483648.0, g) * 2147483648.0;

            long long ql = llrint(yl);
            long long qr = llrint(yr);
            if (ql > (long long)INT32_MAX) ql = INT32_MAX; else if (ql < (long long)INT32_MIN) ql = INT32_MIN;
            if (qr > (long long)INT32_MAX) qr = INT32_MAX; else if (qr < (long long)INT32_MIN) qr = INT32_MIN;
            uint32_t ul = (uint32_t)(int32_t)ql;
            uint32_t ur = (uint32_t)(int32_t)qr;
            p[0] = (uint8_t)(ul & 0xFF);
            p[1] = (uint8_t)((ul >> 8) & 0xFF);
            p[2] = (uint8_t)((ul >> 16) & 0xFF);
            p[3] = (uint8_t)((ul >> 24) & 0xFF);
            p[4] = (uint8_t)(ur & 0xFF);
            p[5] = (uint8_t)((ur >> 8) & 0xFF);
            p[6] = (uint8_t)((ur >> 16) & 0xFF);
            p[7] = (uint8_t)((ur >> 24) & 0xFF);
            p += 8;
        }
    } else if (pcm_format == RAW_FMT_PCM_FLOAT) {
        uint8_t *p = buf;
        for (uint32_t i = 0; i < stereo_frames; i++) {
            double g = next_gain(d);
            float fl = 0.0f, fr = 0.0f;
            memcpy(&fl, p, 4);
            memcpy(&fr, p + 4, 4);
            if (!isfinite(fl)) fl = 0.0f;
            if (!isfinite(fr)) fr = 0.0f;
            float out_l = (float)dsp_process_sample(d, 0, (double)fl, g);
            float out_r = (float)dsp_process_sample(d, 1, (double)fr, g);
            memcpy(p, &out_l, 4);
            memcpy(p + 4, &out_r, 4);
            p += 8;
        }
    }
}

/* ---------------- JNI Exports for NativeAudioDsp ---------------- */

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeCreate(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    RetroDsp *d = (RetroDsp *)malloc(sizeof(RetroDsp));
    if (!d) return 0;
    retro_dsp_init(d);
    return (jlong)(intptr_t)d;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeDestroy(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    RetroDsp *d = (RetroDsp *)(intptr_t)h;
    free(d);
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeReset(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    RetroDsp *d = (RetroDsp *)(intptr_t)h;
    if (d) retro_dsp_reset(d);
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeConfigure(
        JNIEnv *env, jclass cls, jlong h, jint sampleRate, jfloat rgGain,
        jint bassDb, jint midDb, jint trebleDb) {
    (void)env; (void)cls;
    RetroDsp *d = (RetroDsp *)(intptr_t)h;
    if (d) retro_dsp_configure(d, (int)sampleRate, (float)rgGain, (int)bassDb, (int)midDb, (int)trebleDb);
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeProcessBytes(
        JNIEnv *env, jclass cls, jlong h, jbyteArray jbuf, jint stereoFrames, jint pcmFormat) {
    (void)cls;
    RetroDsp *d = (RetroDsp *)(intptr_t)h;
    if (!d || !jbuf || stereoFrames <= 0) return;

    uint32_t bpf;
    if (pcmFormat == RAW_FMT_PCM_16) bpf = 4;
    else if (pcmFormat == RAW_FMT_PCM_24_PACKED) bpf = 6;
    else if (pcmFormat == RAW_FMT_PCM_32 || pcmFormat == RAW_FMT_PCM_FLOAT) bpf = 8;
    else return;

    jsize arrLen = (*env)->GetArrayLength(env, jbuf);
    jsize needBytes = (jsize)((uint32_t)stereoFrames * bpf);
    if (needBytes <= 0 || arrLen < needBytes) return;

    jbyte *ptr = (*env)->GetByteArrayElements(env, jbuf, NULL);
    if (!ptr) return;
    retro_dsp_process_bytes(d, (uint8_t *)ptr, (uint32_t)stereoFrames, (int)pcmFormat);
    (*env)->ReleaseByteArrayElements(env, jbuf, ptr, 0);
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeProcessShorts(
        JNIEnv *env, jclass cls, jlong h, jshortArray jbuf, jint stereoFrames) {
    (void)cls;
    RetroDsp *d = (RetroDsp *)(intptr_t)h;
    if (!d || !jbuf || stereoFrames <= 0) return;

    jsize arrLen = (*env)->GetArrayLength(env, jbuf);
    if (arrLen < stereoFrames * 2) return;

    jshort *ptr = (*env)->GetShortArrayElements(env, jbuf, NULL);
    if (!ptr) return;
    retro_dsp_process_shorts(d, (int16_t *)ptr, (uint32_t)stereoFrames);
    (*env)->ReleaseShortArrayElements(env, jbuf, ptr, 0);
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeResamplerCreate(JNIEnv *env, jclass cls, jint outRate) {
    (void)env; (void)cls;
    RetroResampler *r = (RetroResampler *)malloc(sizeof(RetroResampler));
    if (!r) return 0;
    retro_resampler_init(r, outRate > 0 ? (uint32_t)outRate : 44100u);
    return (jlong)(intptr_t)r;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeResamplerDestroy(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    RetroResampler *r = (RetroResampler *)(intptr_t)h;
    if (!r) return;
    retro_resampler_destroy(r);
    free(r);
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeResamplerReset(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    RetroResampler *r = (RetroResampler *)(intptr_t)h;
    if (r) retro_resampler_reset(r);
}

static inline int32_t bytes_sample_to_q29(const uint8_t *p, int fmt) {
    if (fmt == RAW_FMT_PCM_16) {
        int16_t v = (int16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
        return (int32_t)((uint32_t)(int32_t)v << 14);
    } else if (fmt == RAW_FMT_PCM_24_PACKED) {
        uint32_t u = (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16);
        if (u & 0x800000u) u |= 0xFF000000u;
        return (int32_t)(u << 6);
    } else if (fmt == RAW_FMT_PCM_32) {
        uint32_t u = (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
        int32_t s = (int32_t)u;
        return s >> 2;
    } else {
        float f = 0.0f;
        memcpy(&f, p, 4);
        if (!isfinite(f)) f = 0.0f;
        if (f > 1.0f) f = 1.0f;
        if (f < -1.0f) f = -1.0f;
        return (int32_t)(f * 536870911.0f);
    }
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeAudioDsp_nativeResamplerProcess(
        JNIEnv *env, jclass cls, jlong h, jbyteArray jinBytes, jint inFrames,
        jint inFmt, jint inChannels, jint inRate, jshortArray joutShorts, jint maxOutFrames) {
    (void)cls;
    RetroResampler *r = (RetroResampler *)(intptr_t)h;
    if (!r || !joutShorts || maxOutFrames <= 0 || inChannels <= 0 || inRate <= 0) return -1;

    jsize outLen = (*env)->GetArrayLength(env, joutShorts);
    if (outLen < maxOutFrames * 2) return -1;

    if (inFrames > 0 && jinBytes != NULL) {
        uint32_t bpsBytes = 2;
        if (inFmt == RAW_FMT_PCM_24_PACKED) bpsBytes = 3;
        else if (inFmt == RAW_FMT_PCM_32 || inFmt == RAW_FMT_PCM_FLOAT) bpsBytes = 4;
        else if (inFmt != RAW_FMT_PCM_16) return -1;

        size_t inFrameBytes = (size_t)inChannels * (size_t)bpsBytes;
        jsize inArrLen = (*env)->GetArrayLength(env, jinBytes);
        if ((size_t)inArrLen < (size_t)inFrames * inFrameBytes) return -1;

        uint32_t estOut = (uint32_t)retro_udiv64((uint64_t)inFrames * r->out_rate, (uint64_t)inRate) + 16u;
        if (!retro_resampler_ensure_space(r, estOut)) return -1;

        jbyte *inPtr = (*env)->GetByteArrayElements(env, jinBytes, NULL);
        if (!inPtr) return -1;

        const uint8_t *p = (const uint8_t *)inPtr;
        int do_dither = (inFmt != RAW_FMT_PCM_16 || (uint32_t)inRate != r->out_rate) ? 1 : 0;

        for (jint i = 0; i < inFrames; i++) {
            int32_t l = bytes_sample_to_q29(p, inFmt);
            int32_t r_ch = (inChannels >= 2) ? bytes_sample_to_q29(p + bpsBytes, inFmt) : l;
            if (inChannels > 2) {
                int64_t sum_l = l, sum_r = r_ch;
                if (inChannels >= 4) {
                    int32_t c_ch = bytes_sample_to_q29(p + 2 * bpsBytes, inFmt);
                    sum_l += (c_ch >> 1);
                    sum_r += (c_ch >> 1);
                }
                l = (int32_t)(sum_l >> 1);
                r_ch = (int32_t)(sum_r >> 1);
            }
            if (inFmt == RAW_FMT_PCM_16 && (uint32_t)inRate == r->out_rate && inChannels <= 2) {
                int16_t sl = (int16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
                int16_t sr = (inChannels >= 2)
                        ? (int16_t)((uint16_t)p[2] | ((uint16_t)p[3] << 8))
                        : sl;
                retro_resampler_push_s16_direct(r, sl, sr);
            } else {
                retro_resampler_push_frame_q29(r, l, r_ch, (uint32_t)inRate, do_dither);
            }
            p += inFrameBytes;
        }
        (*env)->ReleaseByteArrayElements(env, jinBytes, inPtr, JNI_ABORT);
    }

    uint32_t avail = r->stage_count < (uint32_t)maxOutFrames ? r->stage_count : (uint32_t)maxOutFrames;
    if (avail > 0) {
        (*env)->SetShortArrayRegion(env, joutShorts, 0, (jsize)(avail * 2),
                                    (const jshort *)(r->stage_pcm + r->stage_head * 2));
        r->stage_head += avail;
        r->stage_count -= avail;
        if (r->stage_count == 0) r->stage_head = 0;
    }
    return (jint)avail;
}
