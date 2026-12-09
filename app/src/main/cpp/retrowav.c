#include "retro_dsp.h"

#include <jni.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <unistd.h>

/*
 * Native WAV / RF64 and AIFF / AIFC decoder + unified JNI bridge
 * for com.retrocorner.player.NativePcmAudioDecoder (handles WAV, AIFF, and DSD).
 */

#define WAV_BUF_SIZE 65536
#define WAV_MAX_CH   8

typedef struct {
    int fd;
    int64_t file_size;
    int64_t data_offset;
    int64_t data_size;
    int64_t data_pos; /* byte offset relative to data_offset */

    uint32_t sample_rate;
    uint32_t channels;
    uint32_t bps;         /* container bit width: 8, 16, 24, 32, 64 */
    uint32_t report_bps;  /* valid bit depth reported to AudioTrack selector */
    uint32_t block_align;
    uint64_t total_samples;
    uint64_t current_sample;

    int is_float;
    int is_big_endian;
    int is_unsigned;

    uint8_t *io_buf;
    size_t io_pos;
    size_t io_len;
    int eof;

    int raw_mode;
    RetroResampler resampler;
    uint8_t *raw_stage;
    size_t raw_stage_cap;
} PcmFileDecoder;

static inline uint16_t read_le16(const uint8_t *p) {
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static inline uint32_t read_le32(const uint8_t *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8)
         | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static inline uint64_t read_le64(const uint8_t *p) {
    return (uint64_t)read_le32(p) | ((uint64_t)read_le32(p + 4) << 32);
}

static inline uint16_t read_be16(const uint8_t *p) {
    return ((uint16_t)p[0] << 8) | (uint16_t)p[1];
}

static inline uint32_t read_be32(const uint8_t *p) {
    return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16)
         | ((uint32_t)p[2] << 8) | (uint32_t)p[3];
}

static uint32_t parse_ieee_ext80_rate(const uint8_t *b) {
    int sign = (b[0] & 0x80) != 0;
    int exp = ((int)(b[0] & 0x7F) << 8) | (int)b[1];
    uint64_t mant = 0;
    for (int i = 2; i < 10; i++) {
        mant = (mant << 8) | b[i];
    }
    if (sign || (exp == 0 && mant == 0) || exp == 0x7FFF) return 0;
    double val = ldexp((double)mant, exp - 16383 - 63);
    if (val <= 0.0 || val > 10000000.0) return 0;
    return (uint32_t)llround(val);
}

static int fd_read_exact(int fd, uint8_t *dst, size_t len) {
    size_t off = 0;
    while (off < len) {
        ssize_t n = read(fd, dst + off, len - off);
        if (n <= 0) return 0;
        off += (size_t)n;
    }
    return 1;
}

static int parse_wav_headers(PcmFileDecoder *d) {
    uint8_t hdr[12];
    if (lseek(d->fd, 0, SEEK_SET) < 0 || !fd_read_exact(d->fd, hdr, 12)) return 0;
    int is_rf64 = (memcmp(hdr, "RF64", 4) == 0);
    if ((!is_rf64 && memcmp(hdr, "RIFF", 4) != 0) || memcmp(hdr + 8, "WAVE", 4) != 0) {
        return 0;
    }

    int got_fmt = 0;
    int got_data = 0;
    uint64_t ds64_data_size = 0;
    int64_t pos = 12;

    while (pos + 8 <= d->file_size) {
        uint8_t ch[8];
        if (lseek(d->fd, (off_t)pos, SEEK_SET) < 0 || !fd_read_exact(d->fd, ch, 8)) break;
        uint32_t csz = read_le32(ch + 4);
        int64_t body = pos + 8;

        if (memcmp(ch, "ds64", 4) == 0 && csz >= 24 && body + 24 <= d->file_size) {
            uint8_t ds[24];
            if (!fd_read_exact(d->fd, ds, 24)) return 0;
            ds64_data_size = read_le64(ds + 8);
        } else if (memcmp(ch, "fmt ", 4) == 0 && csz >= 16 && body + 16 <= d->file_size) {
            uint8_t fmt[40];
            size_t to_read = csz > 40 ? 40 : (size_t)csz;
            if (!fd_read_exact(d->fd, fmt, to_read)) return 0;
            uint16_t tag = read_le16(fmt);
            d->channels = read_le16(fmt + 2);
            d->sample_rate = read_le32(fmt + 4);
            d->block_align = read_le16(fmt + 12);
            d->bps = read_le16(fmt + 14);
            d->report_bps = d->bps;
            d->is_big_endian = 0;
            d->is_float = 0;
            d->is_unsigned = 0;

            if (tag == 1) {
                if (d->bps == 8) d->is_unsigned = 1;
            } else if (tag == 3) {
                d->is_float = 1;
            } else if (tag == 0xFFFE && to_read >= 40) {
                uint16_t valid_bps = read_le16(fmt + 18);
                uint32_t sub_tag = read_le32(fmt + 24);
                static const uint8_t GUID_TAIL[12] = {
                    0x00, 0x00, 0x10, 0x00, 0x80, 0x00,
                    0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71
                };
                if (memcmp(fmt + 28, GUID_TAIL, 12) != 0) return 0;
                if (sub_tag == 1) {
                    d->is_float = 0;
                    if (d->bps == 8) d->is_unsigned = 1;
                } else if (sub_tag == 3) {
                    d->is_float = 1;
                } else {
                    return 0;
                }
                if (valid_bps > 0 && valid_bps <= d->bps) {
                    d->report_bps = valid_bps;
                }
            } else {
                return 0;
            }
            got_fmt = 1;
        } else if (memcmp(ch, "data", 4) == 0) {
            d->data_offset = body;
            uint64_t eff_size = (uint64_t)csz;
            if ((is_rf64 || csz == 0xFFFFFFFFu) && ds64_data_size > 0) {
                eff_size = ds64_data_size;
            }
            int64_t max_avail = d->file_size - body;
            if (max_avail < 0) max_avail = 0;
            d->data_size = ((int64_t)eff_size > max_avail) ? max_avail : (int64_t)eff_size;
            got_data = 1;
            if (got_fmt) break;
        }

        int64_t step = (int64_t)csz + (int64_t)(csz & 1u);
        if (step < 0 || body + step <= pos) break;
        pos = body + step;
    }

    if (!got_fmt || !got_data) return 0;
    if (d->channels == 0 || d->channels > WAV_MAX_CH || d->sample_rate == 0) return 0;
    if (!d->is_float && d->bps != 8 && d->bps != 16 && d->bps != 24 && d->bps != 32) return 0;
    if (d->is_float && d->bps != 32 && d->bps != 64) return 0;

    uint32_t min_align = d->channels * (d->bps / 8u);
    if (d->block_align < min_align) d->block_align = min_align;
    d->total_samples = (uint64_t)(d->data_size / (int64_t)d->block_align);
    return 1;
}

static int parse_aiff_headers(PcmFileDecoder *d) {
    uint8_t hdr[12];
    if (lseek(d->fd, 0, SEEK_SET) < 0 || !fd_read_exact(d->fd, hdr, 12)) return 0;
    if (memcmp(hdr, "FORM", 4) != 0) return 0;
    int is_aifc = (memcmp(hdr + 8, "AIFC", 4) == 0);
    if (!is_aifc && memcmp(hdr + 8, "AIFF", 4) != 0) return 0;

    int got_comm = 0;
    int got_ssnd = 0;
    int64_t pos = 12;

    while (pos + 8 <= d->file_size) {
        uint8_t ch[8];
        if (lseek(d->fd, (off_t)pos, SEEK_SET) < 0 || !fd_read_exact(d->fd, ch, 8)) break;
        uint32_t csz = read_be32(ch + 4);
        int64_t body = pos + 8;

        if (memcmp(ch, "COMM", 4) == 0 && csz >= 18 && body + 18 <= d->file_size) {
            uint8_t comm[22];
            size_t to_read = (is_aifc && csz >= 22) ? 22 : 18;
            if (body + (int64_t)to_read > d->file_size) return 0;
            if (!fd_read_exact(d->fd, comm, to_read)) return 0;

            d->channels = read_be16(comm);
            uint32_t frames = read_be32(comm + 2);
            d->bps = read_be16(comm + 6);
            d->sample_rate = parse_ieee_ext80_rate(comm + 8);
            d->report_bps = d->bps;
            d->is_unsigned = 0;
            d->is_big_endian = 1;
            d->is_float = 0;

            if (is_aifc && to_read >= 22) {
                const uint8_t *comp = comm + 18;
                if (memcmp(comp, "NONE", 4) == 0 || memcmp(comp, "twos", 4) == 0) {
                    d->is_big_endian = 1;
                } else if (memcmp(comp, "sowt", 4) == 0) {
                    d->is_big_endian = 0;
                } else if (memcmp(comp, "fl32", 4) == 0 || memcmp(comp, "FL32", 4) == 0) {
                    d->is_big_endian = 1;
                    d->is_float = 1;
                    d->bps = 32;
                    d->report_bps = 32;
                } else if (memcmp(comp, "fl64", 4) == 0 || memcmp(comp, "FL64", 4) == 0) {
                    d->is_big_endian = 1;
                    d->is_float = 1;
                    d->bps = 64;
                    d->report_bps = 32;
                } else {
                    return 0; /* compressed AIFC unsupported */
                }
            }
            d->total_samples = frames;
            got_comm = 1;
        } else if (memcmp(ch, "SSND", 4) == 0 && csz >= 8 && body + 8 <= d->file_size) {
            uint8_t ss[8];
            if (!fd_read_exact(d->fd, ss, 8)) return 0;
            uint32_t offset = read_be32(ss);
            d->data_offset = body + 8 + (int64_t)offset;
            int64_t declared = (int64_t)csz - 8 - (int64_t)offset;
            if (declared < 0) declared = 0;
            int64_t max_avail = d->file_size - d->data_offset;
            if (max_avail < 0) max_avail = 0;
            d->data_size = declared > max_avail ? max_avail : declared;
            got_ssnd = 1;
            if (got_comm) break;
        }

        int64_t step = (int64_t)csz + (int64_t)(csz & 1u);
        if (step < 0 || body + step <= pos) break;
        pos = body + step;
    }

    if (!got_comm || !got_ssnd) return 0;
    if (d->channels == 0 || d->channels > WAV_MAX_CH || d->sample_rate == 0) return 0;
    if (!d->is_float && d->bps != 8 && d->bps != 16 && d->bps != 24 && d->bps != 32) return 0;
    if (d->is_float && d->bps != 32 && d->bps != 64) return 0;

    d->block_align = d->channels * (d->bps / 8u);
    uint64_t avail_frames = (uint64_t)(d->data_size / (int64_t)d->block_align);
    if (d->total_samples == 0 || d->total_samples > avail_frames) {
        d->total_samples = avail_frames;
    }
    return 1;
}

static PcmFileDecoder *wav_open_impl(const char *path) {
    int fd = open(path, O_RDONLY);
    if (fd < 0) return NULL;

    off_t fsz = lseek(fd, 0, SEEK_END);
    if (fsz <= 12 || lseek(fd, 0, SEEK_SET) < 0) {
        close(fd);
        return NULL;
    }

    PcmFileDecoder *d = (PcmFileDecoder *)calloc(1, sizeof(PcmFileDecoder));
    if (!d) {
        close(fd);
        return NULL;
    }
    d->fd = fd;
    d->file_size = (int64_t)fsz;
    retro_resampler_init(&d->resampler, 44100u);

    uint8_t magic[4];
    if (!fd_read_exact(fd, magic, 4)) {
        close(fd);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return NULL;
    }

    int ok = 0;
    if (memcmp(magic, "RIFF", 4) == 0 || memcmp(magic, "RF64", 4) == 0) {
        ok = parse_wav_headers(d);
    } else if (memcmp(magic, "FORM", 4) == 0) {
        ok = parse_aiff_headers(d);
    }

    if (!ok) {
        close(fd);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return NULL;
    }

    d->io_buf = (uint8_t *)malloc(WAV_BUF_SIZE);
    if (!d->io_buf) {
        close(fd);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return NULL;
    }

    if (lseek(d->fd, (off_t)d->data_offset, SEEK_SET) < 0) {
        close(fd);
        free(d->io_buf);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return NULL;
    }

    return d;
}

static void wav_close_impl(PcmFileDecoder *d) {
    if (!d) return;
    if (d->fd >= 0) close(d->fd);
    free(d->io_buf);
    free(d->raw_stage);
    retro_resampler_destroy(&d->resampler);
    free(d);
}

static inline int32_t read_sample_q31(const PcmFileDecoder *d, const uint8_t *p) {
    if (d->is_float) {
        double fv = 0.0;
        if (d->bps == 32) {
            uint32_t u = d->is_big_endian ? read_be32(p) : read_le32(p);
            float f = 0.0f;
            memcpy(&f, &u, 4);
            fv = (double)f;
        } else {
            uint64_t u;
            if (d->is_big_endian) {
                u = ((uint64_t)read_be32(p) << 32) | (uint64_t)read_be32(p + 4);
            } else {
                u = read_le64(p);
            }
            double dbl = 0.0;
            memcpy(&dbl, &u, 8);
            fv = dbl;
        }
        if (isnan(fv)) fv = 0.0;
        if (fv > 1.0) fv = 1.0;
        if (fv < -1.0) fv = -1.0;
        long long q = llrint(fv * 2147483647.0);
        if (q > INT32_MAX) return INT32_MAX;
        if (q < INT32_MIN) return INT32_MIN;
        return (int32_t)q;
    }

    if (d->bps == 8) {
        int32_t s = d->is_unsigned ? ((int32_t)p[0] - 128) : (int32_t)(int8_t)p[0];
        return (int32_t)((uint32_t)s << 24);
    }
    if (d->bps == 16) {
        uint16_t u = d->is_big_endian ? read_be16(p) : read_le16(p);
        return (int32_t)((uint32_t)(int32_t)(int16_t)u << 16);
    }
    if (d->bps == 24) {
        uint32_t u;
        if (d->is_big_endian) {
            u = ((uint32_t)p[0] << 16) | ((uint32_t)p[1] << 8) | (uint32_t)p[2];
        } else {
            u = (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16);
        }
        if (u & 0x800000u) u |= 0xFF000000u;
        return (int32_t)(u << 8);
    }
    uint32_t u = d->is_big_endian ? read_be32(p) : read_le32(p);
    return (int32_t)u;
}

static inline float read_sample_f32(const PcmFileDecoder *d, const uint8_t *p) {
    if (d->is_float) {
        double fv = 0.0;
        if (d->bps == 32) {
            uint32_t u = d->is_big_endian ? read_be32(p) : read_le32(p);
            float f = 0.0f;
            memcpy(&f, &u, 4);
            fv = (double)f;
        } else {
            uint64_t u = d->is_big_endian
                    ? (((uint64_t)read_be32(p) << 32) | (uint64_t)read_be32(p + 4))
                    : read_le64(p);
            memcpy(&fv, &u, 8);
        }
        if (isnan(fv)) return 0.0f;
        if (fv > 1.0) return 1.0f;
        if (fv < -1.0) return -1.0f;
        return (float)fv;
    }
    int32_t q31 = read_sample_q31(d, p);
    float f = (float)((double)q31 / 2147483648.0);
    if (f > 1.0f) return 1.0f;
    if (f < -1.0f) return -1.0f;
    return f;
}

static uint32_t wav_read_raw_frames(PcmFileDecoder *d, uint32_t max_frames) {
    if (d->eof || d->data_pos >= d->data_size) {
        d->eof = 1;
        return 0;
    }
    size_t avail_bytes = d->io_len - d->io_pos;
    if (avail_bytes < d->block_align) {
        if (avail_bytes > 0 && d->io_pos > 0) {
            memmove(d->io_buf, d->io_buf + d->io_pos, avail_bytes);
        }
        d->io_pos = 0;
        d->io_len = avail_bytes;
        int64_t rem_file = d->data_size - d->data_pos - (int64_t)avail_bytes;
        if (rem_file > 0) {
            size_t want = WAV_BUF_SIZE - d->io_len;
            if ((int64_t)want > rem_file) want = (size_t)rem_file;
            while (want > 0) {
                ssize_t n = read(d->fd, d->io_buf + d->io_len, want);
                if (n <= 0) break;
                d->io_len += (size_t)n;
                want -= (size_t)n;
            }
        }
        avail_bytes = d->io_len - d->io_pos;
    }

    uint32_t avail_frames = (uint32_t)(avail_bytes / d->block_align);
    if (avail_frames == 0) {
        d->eof = 1;
        return 0;
    }
    uint32_t take = avail_frames < max_frames ? avail_frames : max_frames;
    d->data_pos += (int64_t)take * (int64_t)d->block_align;
    return take;
}

static int wav_read_native_pcm_impl(PcmFileDecoder *d, uint8_t *out_bytes, int max_frames, int out_fmt) {
    if (!d || !out_bytes || max_frames <= 0) return -1;
    uint32_t bpf;
    if (out_fmt == RAW_FMT_PCM_16) bpf = 4;
    else if (out_fmt == RAW_FMT_PCM_24_PACKED) bpf = 6;
    else if (out_fmt == RAW_FMT_PCM_32 || out_fmt == RAW_FMT_PCM_FLOAT) bpf = 8;
    else return -1;

    d->raw_mode = 1;
    uint32_t take = wav_read_raw_frames(d, (uint32_t)max_frames);
    if (take == 0) return 0;

    uint32_t sample_bytes = d->bps / 8u;
    uint32_t ch = d->channels;
    const uint8_t *src = d->io_buf + d->io_pos;
    uint8_t *dst = out_bytes;

    for (uint32_t i = 0; i < take; i++) {
        if (out_fmt == RAW_FMT_PCM_FLOAT) {
            float fl = read_sample_f32(d, src);
            float fr = (ch >= 2) ? read_sample_f32(d, src + sample_bytes) : fl;
            if (ch > 2) {
                if (ch >= 4) {
                    float fc = read_sample_f32(d, src + 2 * sample_bytes);
                    fl = (fl + 0.5f * fc) * 0.5f;
                    fr = (fr + 0.5f * fc) * 0.5f;
                } else {
                    fl *= 0.5f;
                    fr *= 0.5f;
                }
            }
            memcpy(dst, &fl, 4);
            memcpy(dst + 4, &fr, 4);
            dst += 8;
        } else {
            int32_t ql = read_sample_q31(d, src);
            int32_t qr = (ch >= 2) ? read_sample_q31(d, src + sample_bytes) : ql;
            if (ch > 2) {
                int64_t sl = ql, sr = qr;
                if (ch >= 4) {
                    int32_t qc = read_sample_q31(d, src + 2 * sample_bytes);
                    sl += (qc >> 1);
                    sr += (qc >> 1);
                }
                ql = (int32_t)(sl >> 1);
                qr = (int32_t)(sr >> 1);
            }
            if (out_fmt == RAW_FMT_PCM_16) {
                uint16_t ul = (uint16_t)(int16_t)(ql >> 16);
                uint16_t ur = (uint16_t)(int16_t)(qr >> 16);
                dst[0] = (uint8_t)(ul & 0xFF);
                dst[1] = (uint8_t)((ul >> 8) & 0xFF);
                dst[2] = (uint8_t)(ur & 0xFF);
                dst[3] = (uint8_t)((ur >> 8) & 0xFF);
                dst += 4;
            } else if (out_fmt == RAW_FMT_PCM_24_PACKED) {
                uint32_t ul = (uint32_t)(ql >> 8);
                uint32_t ur = (uint32_t)(qr >> 8);
                dst[0] = (uint8_t)(ul & 0xFF);
                dst[1] = (uint8_t)((ul >> 8) & 0xFF);
                dst[2] = (uint8_t)((ul >> 16) & 0xFF);
                dst[3] = (uint8_t)(ur & 0xFF);
                dst[4] = (uint8_t)((ur >> 8) & 0xFF);
                dst[5] = (uint8_t)((ur >> 16) & 0xFF);
                dst += 6;
            } else {
                uint32_t ul = (uint32_t)ql;
                uint32_t ur = (uint32_t)qr;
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
        src += d->block_align;
    }

    d->io_pos += (size_t)take * (size_t)d->block_align;
    d->current_sample += take;
    (void)bpf;
    return (int)take;
}

static int wav_read_pcm_impl(PcmFileDecoder *d, int16_t *out_stereo, int max_frames) {
    if (!d || !out_stereo || max_frames <= 0) return -1;
    d->raw_mode = 0;

    while (d->resampler.stage_count == 0 && !d->eof) {
        uint32_t take = wav_read_raw_frames(d, 1024);
        if (take == 0) break;

        uint32_t out_sr = d->resampler.out_rate;
        uint32_t max_out = (uint32_t)retro_udiv64((uint64_t)take * out_sr, d->sample_rate) + 16u;
        if (!retro_resampler_ensure_space(&d->resampler, max_out)) return -1;

        uint32_t sample_bytes = d->bps / 8u;
        uint32_t ch = d->channels;
        const uint8_t *src = d->io_buf + d->io_pos;
        int do_dither = (d->is_float || d->bps > 16 || d->sample_rate != out_sr) ? 1 : 0;

        for (uint32_t i = 0; i < take; i++) {
            int32_t ql = read_sample_q31(d, src);
            int32_t qr = (ch >= 2) ? read_sample_q31(d, src + sample_bytes) : ql;
            if (ch > 2) {
                int64_t sl = ql, sr = qr;
                if (ch >= 4) {
                    int32_t qc = read_sample_q31(d, src + 2 * sample_bytes);
                    sl += (qc >> 1);
                    sr += (qc >> 1);
                }
                ql = (int32_t)(sl >> 1);
                qr = (int32_t)(sr >> 1);
            }

            if (d->sample_rate == out_sr && d->bps == 16 && !d->is_float && ch <= 2) {
                retro_resampler_push_s16_direct(&d->resampler, (int16_t)(ql >> 16), (int16_t)(qr >> 16));
            } else {
                retro_resampler_push_frame_q29(&d->resampler, ql >> 2, qr >> 2, d->sample_rate, do_dither);
            }
            src += d->block_align;
        }
        d->io_pos += (size_t)take * (size_t)d->block_align;
        d->current_sample += take;
    }

    if (d->resampler.stage_count == 0) return 0;
    return (int)retro_resampler_drain_s16(&d->resampler, out_stereo, (uint32_t)max_frames);
}

static int wav_seek_sample_impl(PcmFileDecoder *d, uint64_t target) {
    if (!d) return 0;
    if (d->total_samples > 0 && target > d->total_samples) {
        target = d->total_samples;
    }
    int64_t byte_off = (int64_t)target * (int64_t)d->block_align;
    if (byte_off > d->data_size) byte_off = d->data_size;
    if (lseek(d->fd, (off_t)(d->data_offset + byte_off), SEEK_SET) < 0) return 0;

    d->data_pos = byte_off;
    d->io_pos = 0;
    d->io_len = 0;
    d->eof = (byte_off >= d->data_size) ? 1 : 0;
    d->current_sample = target;
    retro_resampler_reset(&d->resampler);
    return 1;
}

/* ---------------- Unified JNI Exports for NativePcmAudioDecoder ---------------- */

static int detect_dsd_magic(const char *path) {
    int fd = open(path, O_RDONLY);
    if (fd < 0) return 0;
    uint8_t buf[16];
    int n = (int)read(fd, buf, 16);
    close(fd);
    if (n >= 4 && memcmp(buf, "DSD ", 4) == 0) return 1;
    if (n >= 16 && memcmp(buf, "FRM8", 4) == 0 && memcmp(buf + 12, "DSD ", 4) == 0) return 1;
    return 0;
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeOpen(JNIEnv *env, jclass cls, jstring jpath) {
    (void)cls;
    if (!jpath) return 0;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!path) return 0;

    RetroAudioHandle *h = (RetroAudioHandle *)calloc(1, sizeof(RetroAudioHandle));
    if (!h) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return 0;
    }

    if (detect_dsd_magic(path)) {
        h->kind = 2;
        h->impl = dsd_open(path);
    } else {
        h->kind = 1;
        h->impl = wav_open_impl(path);
    }
    (*env)->ReleaseStringUTFChars(env, jpath, path);

    if (!h->impl) {
        free(h);
        return 0;
    }
    return (jlong)(intptr_t)h;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeSetOutputConfig(
        JNIEnv *env, jclass cls, jlong handle, jboolean rawMode, jint outSampleRate) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return;
    uint32_t out_sr = outSampleRate > 0 ? (uint32_t)outSampleRate : 44100u;
    if (h->kind == 1) {
        PcmFileDecoder *d = (PcmFileDecoder *)h->impl;
        d->raw_mode = rawMode ? 1 : 0;
        retro_resampler_set_out_rate(&d->resampler, out_sr);
    } else if (h->kind == 2) {
        dsd_set_output_config(h->impl, rawMode ? 1 : 0, out_sr);
    }
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeGetSampleRate(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return 0;
    if (h->kind == 1) return (jint)((PcmFileDecoder *)h->impl)->sample_rate;
    return (jint)dsd_get_sample_rate(h->impl);
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeGetBitsPerSample(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return 0;
    if (h->kind == 1) return (jint)((PcmFileDecoder *)h->impl)->report_bps;
    return (jint)dsd_get_bits_per_sample(h->impl);
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeGetChannels(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return 0;
    if (h->kind == 1) return (jint)((PcmFileDecoder *)h->impl)->channels;
    return (jint)dsd_get_channels(h->impl);
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeGetTotalSamples(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return 0;
    if (h->kind == 1) return (jlong)((PcmFileDecoder *)h->impl)->total_samples;
    return (jlong)dsd_get_total_samples(h->impl);
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeGetCurrentSample(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl) return 0;
    if (h->kind == 1) return (jlong)((PcmFileDecoder *)h->impl)->current_sample;
    return (jlong)dsd_get_current_sample(h->impl);
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeReadPcm(
        JNIEnv *env, jclass cls, jlong handle, jshortArray jout, jint maxStereoFrames) {
    (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl || !jout || maxStereoFrames <= 0) return -1;

    jsize arrLen = (*env)->GetArrayLength(env, jout);
    if (arrLen < maxStereoFrames * 2) return -1;

    jshort *ptr = (*env)->GetShortArrayElements(env, jout, NULL);
    if (!ptr) return -1;

    int res;
    if (h->kind == 1) {
        res = wav_read_pcm_impl((PcmFileDecoder *)h->impl, (int16_t *)ptr, (int)maxStereoFrames);
    } else {
        res = dsd_read_pcm(h->impl, (int16_t *)ptr, (int)maxStereoFrames);
    }
    (*env)->ReleaseShortArrayElements(env, jout, ptr, res > 0 ? 0 : JNI_ABORT);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeReadNativePcm(
        JNIEnv *env, jclass cls, jlong handle, jbyteArray jout, jint maxStereoFrames, jint outFormat) {
    (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl || !jout || maxStereoFrames <= 0) return -1;

    uint32_t bpf;
    if (outFormat == RAW_FMT_PCM_16) bpf = 4;
    else if (outFormat == RAW_FMT_PCM_24_PACKED) bpf = 6;
    else if (outFormat == RAW_FMT_PCM_32 || outFormat == RAW_FMT_PCM_FLOAT) bpf = 8;
    else return -1;

    jsize arrLen = (*env)->GetArrayLength(env, jout);
    if ((size_t)arrLen < (size_t)maxStereoFrames * (size_t)bpf) return -1;

    jbyte *ptr = (*env)->GetByteArrayElements(env, jout, NULL);
    if (!ptr) return -1;

    int res;
    if (h->kind == 1) {
        res = wav_read_native_pcm_impl((PcmFileDecoder *)h->impl, (uint8_t *)ptr, (int)maxStereoFrames, (int)outFormat);
    } else {
        res = dsd_read_native_pcm(h->impl, (uint8_t *)ptr, (int)maxStereoFrames, (int)outFormat);
    }
    (*env)->ReleaseByteArrayElements(env, jout, ptr, res > 0 ? 0 : JNI_ABORT);
    return (jint)res;
}

JNIEXPORT jboolean JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeSeekSample(
        JNIEnv *env, jclass cls, jlong handle, jlong targetSample) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h || !h->impl || targetSample < 0) return JNI_FALSE;
    int ok;
    if (h->kind == 1) {
        ok = wav_seek_sample_impl((PcmFileDecoder *)h->impl, (uint64_t)targetSample);
    } else {
        ok = dsd_seek_sample(h->impl, (uint64_t)targetSample);
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativePcmAudioDecoder_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RetroAudioHandle *h = (RetroAudioHandle *)(intptr_t)handle;
    if (!h) return;
    if (h->impl) {
        if (h->kind == 1) wav_close_impl((PcmFileDecoder *)h->impl);
        else if (h->kind == 2) dsd_close(h->impl);
    }
    free(h);
}
