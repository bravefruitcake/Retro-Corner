#include "retro_dsp.h"

#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <unistd.h>

/*
 * Native DSD (.dsf & uncompressed .dff) decoder with LUT-accelerated
 * 64-tap Blackman-Harris 8:1 FIR + cascaded 23-tap 2:1 low-pass decimation
 * to 88.2 kHz / 176.4 kHz 24-bit PCM (plus Pass 3 resampler fallback).
 */

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

#define DSD_MAX_CH   6
#define DSD_IO_BUF   65536
#define STAGE2_TAPS  23
#define MAX_STAGE2   4

typedef struct {
    float hist[STAGE2_TAPS];
    int pos;
    int phase;
} Decim2Stage;

typedef struct {
    int fd;
    int64_t file_size;
    int is_dff;
    int lsb_first;

    uint32_t dsd_rate;
    uint32_t channels;
    uint32_t block_size_per_ch; /* DSF only */
    uint64_t total_dsd_samples;

    int64_t data_offset;
    int64_t data_size;

    uint32_t out_pcm_rate;
    int extra_2to1_stages;
    uint32_t bits_per_pcm_sample;
    uint64_t total_pcm_samples;
    uint64_t current_pcm_sample;

    /* Reading state */
    uint8_t *block_buf;        /* DSF interleaved block [channels * block_size_per_ch] */
    uint32_t block_pos;
    uint32_t block_valid;
    uint64_t dsd_bytes_consumed;
    uint64_t total_dsd_bytes_per_ch;

    uint8_t *io_buf;           /* DFF streaming buffer */
    size_t io_pos;
    size_t io_len;
    int eof;

    /* Stage 1 (8:1) 8-byte ring per channel */
    uint8_t s1_hist[DSD_MAX_CH][8];
    int s1_pos[DSD_MAX_CH];

    /* Stage 2+ (2:1) stages per channel */
    Decim2Stage s2[DSD_MAX_CH][MAX_STAGE2];

    /* Decoded PCM staging buffer (stereo float pairs) */
    float *pcm_stage;
    uint32_t pcm_stage_cap;
    uint32_t pcm_stage_head;
    uint32_t pcm_stage_count;

    int raw_mode;
    RetroResampler resampler;
} DsdDecoder;

static pthread_once_t g_tables_once = PTHREAD_ONCE_INIT;
static uint8_t BIT_REV[256];
static float S1_LUT[8][256];
static float S2_TAPS[STAGE2_TAPS];

static void init_dsd_tables(void) {

    for (int i = 0; i < 256; i++) {
        uint8_t v = (uint8_t)i;
        uint8_t r = 0;
        for (int b = 0; b < 8; b++) {
            r = (uint8_t)((r << 1) | ((v >> b) & 1));
        }
        BIT_REV[i] = r;
    }

    /* 64-tap Blackman-Harris windowed-sinc low-pass FIR for Stage 1 (8:1) */
    double taps[64];
    double sum = 0.0;
    const double fc1 = 0.035;
    const double N1 = 63.0;
    for (int n = 0; n < 64; n++) {
        double m = (double)n - N1 * 0.5;
        double h = (m == 0.0) ? (2.0 * fc1) : (sin(2.0 * M_PI * fc1 * m) / (M_PI * m));
        double w = 0.35875
                 - 0.48829 * cos(2.0 * M_PI * n / N1)
                 + 0.14128 * cos(4.0 * M_PI * n / N1)
                 - 0.01168 * cos(6.0 * M_PI * n / N1);
        taps[n] = h * w;
        sum += taps[n];
    }
    /* Normalize and apply +5.0 dB SACD gain (10^(5/20) ~= 1.77828) */
    double scale1 = (sum > 0.0) ? (1.77827941 / sum) : 1.0;
    for (int n = 0; n < 64; n++) {
        taps[n] *= scale1;
    }

    for (int byte_idx = 0; byte_idx < 8; byte_idx++) {
        for (int val = 0; val < 256; val++) {
            double acc = 0.0;
            for (int bit = 0; bit < 8; bit++) {
                int s = ((val >> (7 - bit)) & 1) ? 1 : -1;
                acc += (double)s * taps[byte_idx * 8 + bit];
            }
            S1_LUT[byte_idx][val] = (float)acc;
        }
    }

    /* 23-tap Blackman-Harris windowed-sinc low-pass FIR for 2:1 stages */
    double sum2 = 0.0;
    const double fc2 = 0.22;
    const double N2 = (double)(STAGE2_TAPS - 1);
    double t2[STAGE2_TAPS];
    for (int n = 0; n < STAGE2_TAPS; n++) {
        double m = (double)n - N2 * 0.5;
        double h = (m == 0.0) ? (2.0 * fc2) : (sin(2.0 * M_PI * fc2 * m) / (M_PI * m));
        double w = 0.35875
                 - 0.48829 * cos(2.0 * M_PI * n / N2)
                 + 0.14128 * cos(4.0 * M_PI * n / N2)
                 - 0.01168 * cos(6.0 * M_PI * n / N2);
        t2[n] = h * w;
        sum2 += t2[n];
    }
    double scale2 = (sum2 > 0.0) ? (1.0 / sum2) : 1.0;
    for (int n = 0; n < STAGE2_TAPS; n++) {
        S2_TAPS[n] = (float)(t2[n] * scale2);
    }
}

static inline uint32_t rd_le32(const uint8_t *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8)
         | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static inline uint64_t rd_le64(const uint8_t *p) {
    return (uint64_t)rd_le32(p) | ((uint64_t)rd_le32(p + 4) << 32);
}

static inline uint16_t rd_be16(const uint8_t *p) {
    return ((uint16_t)p[0] << 8) | (uint16_t)p[1];
}

static inline uint32_t rd_be32(const uint8_t *p) {
    return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16)
         | ((uint32_t)p[2] << 8) | (uint32_t)p[3];
}

static inline uint64_t rd_be64(const uint8_t *p) {
    return ((uint64_t)rd_be32(p) << 32) | (uint64_t)rd_be32(p + 4);
}

static int read_all(int fd, uint8_t *dst, size_t len) {
    size_t off = 0;
    while (off < len) {
        ssize_t n = read(fd, dst + off, len - off);
        if (n <= 0) return 0;
        off += (size_t)n;
    }
    return 1;
}

static int parse_dsf(DsdDecoder *d) {
    uint8_t hdr[28];
    if (lseek(d->fd, 0, SEEK_SET) < 0 || !read_all(d->fd, hdr, 28)) return 0;
    if (memcmp(hdr, "DSD ", 4) != 0) return 0;
    uint64_t dsd_sz = rd_le64(hdr + 4);
    if (dsd_sz < 28) return 0;

    uint8_t fmt[52];
    if (lseek(d->fd, (off_t)dsd_sz, SEEK_SET) < 0 || !read_all(d->fd, fmt, 52)) return 0;
    if (memcmp(fmt, "fmt ", 4) != 0) return 0;
    uint64_t fmt_sz = rd_le64(fmt + 4);
    uint32_t fmt_ver = rd_le32(fmt + 12);
    uint32_t fmt_id = rd_le32(fmt + 16);
    uint32_t ch = rd_le32(fmt + 24);
    uint32_t sr = rd_le32(fmt + 28);
    uint32_t bps = rd_le32(fmt + 32);
    uint64_t sample_cnt = rd_le64(fmt + 36);
    uint32_t block_sz = rd_le32(fmt + 44);

    if (fmt_sz < 52 || fmt_ver != 1 || fmt_id != 0) return 0;
    if (ch == 0 || ch > DSD_MAX_CH || sr == 0 || block_sz == 0 || block_sz > 1048576u) return 0;
    if (bps != 1 && bps != 8) return 0;

    int64_t data_hdr_off = (int64_t)dsd_sz + (int64_t)fmt_sz;
    uint8_t dh[12];
    if (lseek(d->fd, (off_t)data_hdr_off, SEEK_SET) < 0 || !read_all(d->fd, dh, 12)) return 0;
    if (memcmp(dh, "data", 4) != 0) return 0;
    uint64_t data_sz = rd_le64(dh + 4);

    d->is_dff = 0;
    d->lsb_first = (bps == 1) ? 1 : 0;
    d->channels = ch;
    d->dsd_rate = sr;
    d->block_size_per_ch = block_sz;
    d->data_offset = data_hdr_off + 12;
    int64_t max_avail = d->file_size - d->data_offset;
    if (max_avail <= 0) return 0;
    int64_t payload = (data_sz > 12) ? (int64_t)(data_sz - 12) : max_avail;
    d->data_size = payload > max_avail ? max_avail : payload;

    uint64_t max_bytes_per_ch = (uint64_t)d->data_size / (uint64_t)ch;
    uint64_t spec_bytes_per_ch = (sample_cnt + 7ULL) / 8ULL;
    d->total_dsd_bytes_per_ch = (spec_bytes_per_ch > 0 && spec_bytes_per_ch <= max_bytes_per_ch)
            ? spec_bytes_per_ch : max_bytes_per_ch;
    d->total_dsd_samples = sample_cnt > 0 ? sample_cnt : (d->total_dsd_bytes_per_ch * 8ULL);

    d->block_buf = (uint8_t *)malloc((size_t)ch * (size_t)block_sz);
    if (!d->block_buf) return 0;
    return 1;
}

static int parse_dff(DsdDecoder *d) {
    uint8_t hdr[16];
    if (lseek(d->fd, 0, SEEK_SET) < 0 || !read_all(d->fd, hdr, 16)) return 0;
    if (memcmp(hdr, "FRM8", 4) != 0 || memcmp(hdr + 12, "DSD ", 4) != 0) return 0;
    uint64_t frm_sz = rd_be64(hdr + 4);
    int64_t frm_end = (int64_t)frm_sz + 12;
    if (frm_end > d->file_size || frm_end <= 16) frm_end = d->file_size;

    int got_fs = 0, got_chnl = 0, got_dsd = 0;
    int64_t pos = 16;

    while (pos + 12 <= frm_end) {
        uint8_t ch[12];
        if (lseek(d->fd, (off_t)pos, SEEK_SET) < 0 || !read_all(d->fd, ch, 12)) break;
        uint64_t csz = rd_be64(ch + 4);
        int64_t body = pos + 12;

        if (memcmp(ch, "PROP", 4) == 0 && csz >= 4 && body + 4 <= frm_end) {
            uint8_t ptype[4];
            if (!read_all(d->fd, ptype, 4)) return 0;
            if (memcmp(ptype, "SND ", 4) == 0) {
                int64_t sub_end = body + (int64_t)csz;
                if (sub_end > frm_end) sub_end = frm_end;
                int64_t sp = body + 4;
                while (sp + 12 <= sub_end) {
                    uint8_t sch[12];
                    if (lseek(d->fd, (off_t)sp, SEEK_SET) < 0 || !read_all(d->fd, sch, 12)) break;
                    uint64_t scsz = rd_be64(sch + 4);
                    int64_t sbody = sp + 12;
                    if (memcmp(sch, "FS  ", 4) == 0 && scsz >= 4 && sbody + 4 <= sub_end) {
                        uint8_t fb[4];
                        if (!read_all(d->fd, fb, 4)) return 0;
                        d->dsd_rate = rd_be32(fb);
                        got_fs = 1;
                    } else if (memcmp(sch, "CHNL", 4) == 0 && scsz >= 2 && sbody + 2 <= sub_end) {
                        uint8_t cb[2];
                        if (!read_all(d->fd, cb, 2)) return 0;
                        d->channels = rd_be16(cb);
                        got_chnl = 1;
                    } else if (memcmp(sch, "CMPR", 4) == 0 && scsz >= 4 && sbody + 4 <= sub_end) {
                        uint8_t cmpr[4];
                        if (!read_all(d->fd, cmpr, 4)) return 0;
                        if (memcmp(cmpr, "DSD ", 4) != 0) return 0; /* Reject DST compressed DFF */
                    }
                    int64_t sstep = (int64_t)scsz + (int64_t)(scsz & 1ULL);
                    if (sstep < 0 || sbody + sstep <= sp) break;
                    sp = sbody + sstep;
                }
            }
        } else if (memcmp(ch, "DSD ", 4) == 0) {
            d->data_offset = body;
            int64_t max_avail = frm_end - body;
            if (max_avail < 0) max_avail = 0;
            d->data_size = ((int64_t)csz > max_avail) ? max_avail : (int64_t)csz;
            got_dsd = 1;
            break;
        }

        int64_t step = (int64_t)csz + (int64_t)(csz & 1ULL);
        if (step < 0 || body + step <= pos) break;
        pos = body + step;
    }

    if (!got_fs || !got_chnl || !got_dsd) return 0;
    if (d->channels == 0 || d->channels > DSD_MAX_CH || d->dsd_rate == 0) return 0;

    d->is_dff = 1;
    d->lsb_first = 0;
    d->total_dsd_bytes_per_ch = (uint64_t)d->data_size / (uint64_t)d->channels;
    d->total_dsd_samples = d->total_dsd_bytes_per_ch * 8ULL;
    d->io_buf = (uint8_t *)malloc(DSD_IO_BUF);
    if (!d->io_buf) return 0;
    return 1;
}

static void configure_decimation(DsdDecoder *d) {
    /*
     * DSD64 (2.8224 MHz) -> 32:1 -> 88.2 kHz (Stage 1 8:1 + 2x 2:1)
     * DSD128 (5.6448 MHz) -> 32:1 -> 176.4 kHz (Stage 1 8:1 + 2x 2:1)
     * DSD256 (11.2896 MHz) -> 64:1 -> 176.4 kHz (Stage 1 8:1 + 3x 2:1)
     * DSD512 (22.5792 MHz) -> 128:1 -> 176.4 kHz (Stage 1 8:1 + 4x 2:1)
     */
    int extra = 2;
    if (d->dsd_rate >= 20000000u) extra = 4;
    else if (d->dsd_rate >= 10000000u) extra = 3;
    else if (d->dsd_rate >= 4000000u) extra = 2;
    else extra = 2;

    uint32_t ratio = 8u << extra;
    d->extra_2to1_stages = extra;
    d->bits_per_pcm_sample = ratio;
    d->out_pcm_rate = d->dsd_rate / ratio;
    if (d->out_pcm_rate == 0) d->out_pcm_rate = 88200u;
    d->total_pcm_samples = d->total_dsd_samples / ratio;
}

static void reset_filters(DsdDecoder *d) {
    for (uint32_t c = 0; c < DSD_MAX_CH; c++) {
        memset(d->s1_hist[c], 0x55, 8); /* neutral alternating bit pattern */
        d->s1_pos[c] = 0;
        for (int s = 0; s < MAX_STAGE2; s++) {
            memset(d->s2[c][s].hist, 0, sizeof(d->s2[c][s].hist));
            d->s2[c][s].pos = 0;
            d->s2[c][s].phase = 0;
        }
    }
    d->pcm_stage_head = 0;
    d->pcm_stage_count = 0;
    retro_resampler_reset(&d->resampler);
}

static inline float stage1_step(DsdDecoder *d, uint32_t ch, uint8_t dsd_byte) {
    uint8_t b = d->lsb_first ? BIT_REV[dsd_byte] : dsd_byte;
    int pos = d->s1_pos[ch];
    d->s1_hist[ch][pos] = b;
    d->s1_pos[ch] = (pos + 1) & 7;

    /* Index oldest -> newest across 8-byte ring */
    int idx = d->s1_pos[ch];
    float acc = 0.0f;
    for (int k = 0; k < 8; k++) {
        acc += S1_LUT[k][d->s1_hist[ch][(idx + k) & 7]];
    }
    return acc;
}

static inline int stage2_step(Decim2Stage *st, float in, float *out) {
    st->hist[st->pos] = in;
    st->pos = (st->pos + 1) % STAGE2_TAPS;
    st->phase ^= 1;
    if (st->phase != 0) return 0;

    float acc = 0.0f;
    int idx = st->pos;
    for (int k = 0; k < STAGE2_TAPS; k++) {
        acc += S2_TAPS[k] * st->hist[idx];
        idx++;
        if (idx == STAGE2_TAPS) idx = 0;
    }
    *out = acc;
    return 1;
}

static int ensure_pcm_stage(DsdDecoder *d, uint32_t extra_frames) {
    if (d->pcm_stage_head + d->pcm_stage_count + extra_frames <= d->pcm_stage_cap) return 1;
    if (d->pcm_stage_head > 0 && d->pcm_stage_count > 0) {
        memmove(d->pcm_stage, d->pcm_stage + d->pcm_stage_head * 2, (size_t)d->pcm_stage_count * 8);
    }
    d->pcm_stage_head = 0;
    if (d->pcm_stage_count + extra_frames <= d->pcm_stage_cap) return 1;
    uint32_t need = d->pcm_stage_count + extra_frames + 1024;
    float *p = (float *)realloc(d->pcm_stage, (size_t)need * 2 * sizeof(float));
    if (!p) return 0;
    d->pcm_stage = p;
    d->pcm_stage_cap = need;
    return 1;
}

static int feed_dsd_bytes_slice(DsdDecoder *d, uint32_t target_pcm_frames) {
    uint32_t ratio_bytes = d->bits_per_pcm_sample / 8u; /* 4, 8, or 16 */
    if (!ensure_pcm_stage(d, target_pcm_frames + 8)) return 0;

    uint32_t produced = 0;
    while (produced < target_pcm_frames && !d->eof) {
        if (d->dsd_bytes_consumed >= d->total_dsd_bytes_per_ch) {
            d->eof = 1;
            break;
        }

        uint8_t ch_bytes[DSD_MAX_CH];
        if (!d->is_dff) {
            if (d->block_pos >= d->block_valid) {
                size_t blk_total = (size_t)d->channels * (size_t)d->block_size_per_ch;
                int64_t cur_off = lseek(d->fd, 0, SEEK_CUR);
                int64_t rem_file = (d->data_offset + d->data_size) - cur_off;
                if (rem_file < (int64_t)blk_total) {
                    d->eof = 1;
                    break;
                }
                if (!read_all(d->fd, d->block_buf, blk_total)) {
                    d->eof = 1;
                    break;
                }
                d->block_pos = 0;
                uint64_t rem_ch = d->total_dsd_bytes_per_ch - d->dsd_bytes_consumed;
                d->block_valid = rem_ch < d->block_size_per_ch ? (uint32_t)rem_ch : d->block_size_per_ch;
            }
            for (uint32_t c = 0; c < d->channels; c++) {
                ch_bytes[c] = d->block_buf[(size_t)c * (size_t)d->block_size_per_ch + d->block_pos];
            }
            d->block_pos++;
        } else {
            if (d->io_pos + d->channels > d->io_len) {
                size_t rem = d->io_len - d->io_pos;
                if (rem > 0 && d->io_pos > 0) {
                    memmove(d->io_buf, d->io_buf + d->io_pos, rem);
                }
                d->io_pos = 0;
                d->io_len = rem;
                int64_t cur_off = lseek(d->fd, 0, SEEK_CUR);
                int64_t rem_file = (d->data_offset + d->data_size) - cur_off;
                if (rem_file > 0) {
                    size_t want = DSD_IO_BUF - d->io_len;
                    if ((int64_t)want > rem_file) want = (size_t)rem_file;
                    while (want > 0) {
                        ssize_t n = read(d->fd, d->io_buf + d->io_len, want);
                        if (n <= 0) break;
                        d->io_len += (size_t)n;
                        want -= (size_t)n;
                    }
                }
                if (d->io_len < d->channels) {
                    d->eof = 1;
                    break;
                }
            }
            for (uint32_t c = 0; c < d->channels; c++) {
                ch_bytes[c] = d->io_buf[d->io_pos + c];
            }
            d->io_pos += d->channels;
        }
        d->dsd_bytes_consumed++;

        int out_ready = 0;
        float ch_out[DSD_MAX_CH];
        for (uint32_t c = 0; c < d->channels; c++) {
            float v = stage1_step(d, c, ch_bytes[c]);
            int ok = 1;
            for (int s = 0; s < d->extra_2to1_stages; s++) {
                float next_v = 0.0f;
                if (!stage2_step(&d->s2[c][s], v, &next_v)) {
                    ok = 0;
                    break;
                }
                v = next_v;
            }
            if (ok) {
                ch_out[c] = v;
                out_ready = 1;
            }
        }

        if (out_ready) {
            float fl = ch_out[0];
            float fr = (d->channels >= 2) ? ch_out[1] : ch_out[0];
            if (d->channels > 2) {
                if (d->channels >= 4) {
                    float fc = ch_out[2];
                    fl = (fl + 0.5f * fc) * 0.5f;
                    fr = (fr + 0.5f * fc) * 0.5f;
                } else {
                    fl *= 0.5f;
                    fr *= 0.5f;
                }
            }
            uint32_t idx = (d->pcm_stage_head + d->pcm_stage_count) * 2;
            d->pcm_stage[idx] = fl;
            d->pcm_stage[idx + 1] = fr;
            d->pcm_stage_count++;
            produced++;
        }
    }
    (void)ratio_bytes;
    return 1;
}

static inline float soft_clip_f(float x) {
    float ax = fabsf(x);
    if (ax <= 0.98f) return x;
    return copysignf(0.98f + 0.02f * tanhf((ax - 0.98f) / 0.02f), x);
}

void *dsd_open(const char *path) {
    pthread_once(&g_tables_once, init_dsd_tables);
    int fd = open(path, O_RDONLY);
    if (fd < 0) return NULL;
    off_t fsz = lseek(fd, 0, SEEK_END);
    if (fsz <= 32 || lseek(fd, 0, SEEK_SET) < 0) {
        close(fd);
        return NULL;
    }

    DsdDecoder *d = (DsdDecoder *)calloc(1, sizeof(DsdDecoder));
    if (!d) {
        close(fd);
        return NULL;
    }
    d->fd = fd;
    d->file_size = (int64_t)fsz;
    retro_resampler_init(&d->resampler, 44100u);

    uint8_t magic[4];
    if (!read_all(fd, magic, 4)) {
        dsd_close(d);
        return NULL;
    }

    int ok = 0;
    if (memcmp(magic, "DSD ", 4) == 0) {
        ok = parse_dsf(d);
    } else if (memcmp(magic, "FRM8", 4) == 0) {
        ok = parse_dff(d);
    }
    if (!ok) {
        dsd_close(d);
        return NULL;
    }

    configure_decimation(d);
    reset_filters(d);
    if (lseek(d->fd, (off_t)d->data_offset, SEEK_SET) < 0) {
        dsd_close(d);
        return NULL;
    }
    return d;
}

void dsd_close(void *impl) {
    DsdDecoder *d = (DsdDecoder *)impl;
    if (!d) return;
    if (d->fd >= 0) close(d->fd);
    free(d->block_buf);
    free(d->io_buf);
    free(d->pcm_stage);
    retro_resampler_destroy(&d->resampler);
    free(d);
}

void dsd_set_output_config(void *impl, int raw_mode, uint32_t out_sample_rate) {
    DsdDecoder *d = (DsdDecoder *)impl;
    if (!d) return;
    d->raw_mode = raw_mode ? 1 : 0;
    retro_resampler_set_out_rate(&d->resampler, out_sample_rate > 0 ? out_sample_rate : 44100u);
}

uint32_t dsd_get_sample_rate(void *impl) {
    DsdDecoder *d = (DsdDecoder *)impl;
    return d ? d->out_pcm_rate : 0;
}

uint32_t dsd_get_bits_per_sample(void *impl) {
    (void)impl;
    return 24u;
}

uint32_t dsd_get_channels(void *impl) {
    DsdDecoder *d = (DsdDecoder *)impl;
    return d ? d->channels : 0;
}

uint64_t dsd_get_total_samples(void *impl) {
    DsdDecoder *d = (DsdDecoder *)impl;
    return d ? d->total_pcm_samples : 0;
}

uint64_t dsd_get_current_sample(void *impl) {
    DsdDecoder *d = (DsdDecoder *)impl;
    return d ? d->current_pcm_sample : 0;
}

int dsd_read_native_pcm(void *impl, uint8_t *out_bytes, int max_frames, int out_format) {
    DsdDecoder *d = (DsdDecoder *)impl;
    if (!d || !out_bytes || max_frames <= 0) return -1;
    d->raw_mode = 1;

    while (d->pcm_stage_count == 0 && !d->eof) {
        if (!feed_dsd_bytes_slice(d, (uint32_t)max_frames)) return -1;
    }
    if (d->pcm_stage_count == 0) return 0;

    uint32_t take = d->pcm_stage_count < (uint32_t)max_frames ? d->pcm_stage_count : (uint32_t)max_frames;
    const float *src = d->pcm_stage + d->pcm_stage_head * 2;
    uint8_t *dst = out_bytes;

    for (uint32_t i = 0; i < take; i++) {
        float fl = soft_clip_f(src[i * 2]);
        float fr = soft_clip_f(src[i * 2 + 1]);
        if (out_format == RAW_FMT_PCM_FLOAT) {
            memcpy(dst, &fl, 4);
            memcpy(dst + 4, &fr, 4);
            dst += 8;
        } else if (out_format == RAW_FMT_PCM_16) {
            long ql = lrint((double)fl * 32767.0);
            long qr = lrint((double)fr * 32767.0);
            if (ql > 32767) ql = 32767; else if (ql < -32768) ql = -32768;
            if (qr > 32767) qr = 32767; else if (qr < -32768) qr = -32768;
            uint16_t ul = (uint16_t)(int16_t)ql;
            uint16_t ur = (uint16_t)(int16_t)qr;
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)(ur & 0xFF);
            dst[3] = (uint8_t)((ur >> 8) & 0xFF);
            dst += 4;
        } else if (out_format == RAW_FMT_PCM_24_PACKED) {
            long long ql = llrint((double)fl * 8388607.0);
            long long qr = llrint((double)fr * 8388607.0);
            if (ql > 8388607LL) ql = 8388607LL; else if (ql < -8388608LL) ql = -8388608LL;
            if (qr > 8388607LL) qr = 8388607LL; else if (qr < -8388608LL) qr = -8388608LL;
            uint32_t ul = (uint32_t)(int32_t)ql;
            uint32_t ur = (uint32_t)(int32_t)qr;
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)((ul >> 16) & 0xFF);
            dst[3] = (uint8_t)(ur & 0xFF);
            dst[4] = (uint8_t)((ur >> 8) & 0xFF);
            dst[5] = (uint8_t)((ur >> 16) & 0xFF);
            dst += 6;
        } else {
            long long ql = llrint((double)fl * 2147483647.0);
            long long qr = llrint((double)fr * 2147483647.0);
            if (ql > INT32_MAX) ql = INT32_MAX; else if (ql < INT32_MIN) ql = INT32_MIN;
            if (qr > INT32_MAX) qr = INT32_MAX; else if (qr < INT32_MIN) qr = INT32_MIN;
            uint32_t ul = (uint32_t)(int32_t)ql;
            uint32_t ur = (uint32_t)(int32_t)qr;
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)((ul >> 16) & 0xFF);
            dst[3] = (uint8_t)((ul >> 24) & 0xFF);
            dst[4] = (uint8_t)(ur & 0xFF);
            dst[5] = (uint8_t)((ur >> 8) & 0xFF);
            dst[6] = (uint8_t)((ur >> 16) & 0xFF);
            dst[7] = (uint8_t)((ur >> 24) & 0xFF);
            dst += 8;
        }
    }

    d->pcm_stage_head += take;
    d->pcm_stage_count -= take;
    if (d->pcm_stage_count == 0) d->pcm_stage_head = 0;
    d->current_pcm_sample += take;
    return (int)take;
}

int dsd_read_pcm(void *impl, int16_t *out_stereo, int max_frames) {
    DsdDecoder *d = (DsdDecoder *)impl;
    if (!d || !out_stereo || max_frames <= 0) return -1;
    d->raw_mode = 0;

    while (d->resampler.stage_count == 0 && !d->eof) {
        if (d->pcm_stage_count == 0) {
            if (!feed_dsd_bytes_slice(d, 512)) return -1;
        }
        if (d->pcm_stage_count == 0) break;

        uint32_t n = d->pcm_stage_count;
        uint32_t out_sr = d->resampler.out_rate;
        uint32_t est = (uint32_t)retro_udiv64((uint64_t)n * out_sr, d->out_pcm_rate) + 16u;
        if (!retro_resampler_ensure_space(&d->resampler, est)) return -1;

        const float *src = d->pcm_stage + d->pcm_stage_head * 2;
        for (uint32_t i = 0; i < n; i++) {
            float fl = soft_clip_f(src[i * 2]);
            float fr = soft_clip_f(src[i * 2 + 1]);
            int32_t ql = (int32_t)((double)fl * 536870911.0);
            int32_t qr = (int32_t)((double)fr * 536870911.0);
            retro_resampler_push_frame_q29(&d->resampler, ql, qr, d->out_pcm_rate, 1);
        }
        d->pcm_stage_head = 0;
        d->pcm_stage_count = 0;
        d->current_pcm_sample += n;
    }

    if (d->resampler.stage_count == 0) return 0;
    return (int)retro_resampler_drain_s16(&d->resampler, out_stereo, (uint32_t)max_frames);
}

int dsd_seek_sample(void *impl, uint64_t target_sample) {
    DsdDecoder *d = (DsdDecoder *)impl;
    if (!d) return 0;
    if (d->total_pcm_samples > 0 && target_sample > d->total_pcm_samples) {
        target_sample = d->total_pcm_samples;
    }

    reset_filters(d);

    uint64_t pre_roll_pcm = target_sample > 16ULL ? 16ULL : target_sample;
    uint64_t start_pcm = target_sample - pre_roll_pcm;
    uint64_t ratio_bytes = (uint64_t)(d->bits_per_pcm_sample / 8u);
    uint64_t target_dsd_byte = start_pcm * ratio_bytes;
    if (target_dsd_byte > d->total_dsd_bytes_per_ch) {
        target_dsd_byte = d->total_dsd_bytes_per_ch;
    }

    if (!d->is_dff) {
        uint64_t blk_idx = retro_udiv64(target_dsd_byte, d->block_size_per_ch);
        uint32_t in_blk = (uint32_t)(target_dsd_byte - blk_idx * d->block_size_per_ch);
        int64_t file_off = d->data_offset + (int64_t)(blk_idx * (uint64_t)d->channels * (uint64_t)d->block_size_per_ch);
        if (lseek(d->fd, (off_t)file_off, SEEK_SET) < 0) return 0;

        d->dsd_bytes_consumed = blk_idx * (uint64_t)d->block_size_per_ch;
        d->block_pos = 0;
        d->block_valid = 0;
        d->eof = 0;

        if (in_blk > 0) {
            size_t blk_total = (size_t)d->channels * (size_t)d->block_size_per_ch;
            int64_t rem_file = (d->data_offset + d->data_size) - file_off;
            if (rem_file < (int64_t)blk_total || !read_all(d->fd, d->block_buf, blk_total)) {
                d->eof = 1;
                return 0;
            }
            uint64_t rem_ch = d->total_dsd_bytes_per_ch - d->dsd_bytes_consumed;
            d->block_valid = rem_ch < d->block_size_per_ch ? (uint32_t)rem_ch : d->block_size_per_ch;
            d->block_pos = in_blk < d->block_valid ? in_blk : d->block_valid;
            d->dsd_bytes_consumed += d->block_pos;
        }
    } else {
        int64_t file_off = d->data_offset + (int64_t)(target_dsd_byte * (uint64_t)d->channels);
        if (lseek(d->fd, (off_t)file_off, SEEK_SET) < 0) return 0;
        d->dsd_bytes_consumed = target_dsd_byte;
        d->io_pos = 0;
        d->io_len = 0;
        d->eof = (target_dsd_byte >= d->total_dsd_bytes_per_ch) ? 1 : 0;
    }

    if (pre_roll_pcm > 0 && !d->eof) {
        feed_dsd_bytes_slice(d, (uint32_t)pre_roll_pcm);
        d->pcm_stage_head = 0;
        d->pcm_stage_count = 0;
    }
    d->current_pcm_sample = target_sample;
    return 1;
}
