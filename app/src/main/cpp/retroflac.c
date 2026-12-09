#include "retro_dsp.h"

#include <jni.h>
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <unistd.h>

/*
 * Self-contained RFC 9639 FLAC decoder + multi-stage resampler + TPDF dither
 * targeting ARM64 / ARMv7 / x86_64 (Android 8+ / API 26+).
 *
 * Supports:
 * - 8 / 12 / 16 / 20 / 24 / 32-bit PCM FLAC (including 33-bit side channels via int64_t)
 * - 8 kHz to 192 kHz (and arbitrary sample rates)
 * - CONSTANT, VERBATIM, FIXED (0..4), LPC (1..32), RICE & RICE2 residuals
 * - Wasted bits, channel decorrelation (Independent, Left-Side, Right-Side, Mid-Side)
 * - Full Frame CRC-8 & CRC-16 verification
 * - SEEKTABLE + binary frame-sync fallback seeking
 * - Native PCM output (16/24-packed/32/float) & configurable resampling + TPDF dither
 */

#define READ_BUF_SIZE 65536
#define MAX_CHANNELS 8

typedef struct {
    uint64_t sample_number;
    uint64_t stream_offset;
    uint16_t frame_samples;
} SeekPoint;

typedef struct {
    int fd;
    int64_t file_size;
    int64_t audio_offset;

    /* Stream metadata */
    uint32_t sample_rate;
    uint32_t channels;
    uint32_t bps;
    uint32_t min_blocksize;
    uint32_t max_blocksize;
    uint64_t total_samples;

    /* Seek table */
    SeekPoint *seek_points;
    uint32_t seek_count;

    /* Buffered reader */
    uint8_t *buf;
    size_t buf_pos;
    size_t buf_len;
    int64_t buf_file_start;

    /* Bit reader */
    uint64_t bitbuf;
    int bitcnt;
    uint8_t crc8;
    uint16_t crc16;

    /* Decoded frame storage */
    uint32_t frame_block_cap;
    int64_t *ch_buf[MAX_CHANNELS];
    uint32_t frame_samples;
    uint32_t frame_channels;
    uint32_t frame_bps;
    uint32_t frame_rate;
    uint64_t current_sample;
    int eof;

    /* Shared resampler + 16-bit staging queue */
    RetroResampler resampler;

    /* Native bit-perfect passthrough state */
    int raw_mode;
    uint32_t raw_pos;
    uint8_t *raw_stage;
    size_t raw_stage_cap;
} FlacDecoder;

static const uint8_t CRC8_TABLE[256] = {
    0x00,0x07,0x0E,0x09,0x1C,0x1B,0x12,0x15,0x38,0x3F,0x36,0x31,0x24,0x23,0x2A,0x2D,
    0x70,0x77,0x7E,0x79,0x6C,0x6B,0x62,0x65,0x48,0x4F,0x46,0x41,0x54,0x53,0x5A,0x5D,
    0xE0,0xE7,0xEE,0xE9,0xFC,0xFB,0xF2,0xF5,0xD8,0xDF,0xD6,0xD1,0xC4,0xC3,0xCA,0xCD,
    0x90,0x97,0x9E,0x99,0x8C,0x8B,0x82,0x85,0xA8,0xAF,0xA6,0xA1,0xB4,0xB3,0xBA,0xBD,
    0xC7,0xC0,0xC9,0xCE,0xDB,0xDC,0xD5,0xD2,0xFF,0xF8,0xF1,0xF6,0xE3,0xE4,0xED,0xEA,
    0xB7,0xB0,0xB9,0xBE,0xAB,0xAC,0xA5,0xA2,0x8F,0x88,0x81,0x86,0x93,0x94,0x9D,0x9A,
    0x27,0x20,0x29,0x2E,0x3B,0x3C,0x35,0x32,0x1F,0x18,0x11,0x16,0x03,0x04,0x0D,0x0A,
    0x57,0x50,0x59,0x5E,0x4B,0x4C,0x45,0x42,0x6F,0x68,0x61,0x66,0x73,0x74,0x7D,0x7A,
    0x89,0x8E,0x87,0x80,0x95,0x92,0x9B,0x9C,0xB1,0xB6,0xBF,0xB8,0xAD,0xAA,0xA3,0xA4,
    0xF9,0xFE,0xF7,0xF0,0xE5,0xE2,0xEB,0xEC,0xC1,0xC6,0xCF,0xC8,0xDD,0xDA,0xD3,0xD4,
    0x69,0x6E,0x67,0x60,0x75,0x72,0x7B,0x7C,0x51,0x56,0x5F,0x58,0x4D,0x4A,0x43,0x44,
    0x19,0x1E,0x17,0x10,0x05,0x02,0x0B,0x0C,0x21,0x26,0x2F,0x28,0x3D,0x3A,0x33,0x34,
    0x4E,0x49,0x40,0x47,0x52,0x55,0x5C,0x5B,0x76,0x71,0x78,0x7F,0x6A,0x6D,0x64,0x63,
    0x3E,0x39,0x30,0x37,0x22,0x25,0x2C,0x2B,0x06,0x01,0x08,0x0F,0x1A,0x1D,0x14,0x13,
    0xAE,0xA9,0xA0,0xA7,0xB2,0xB5,0xBC,0xBB,0x96,0x91,0x98,0x9F,0x8A,0x8D,0x84,0x83,
    0xDE,0xD9,0xD0,0xD7,0xC2,0xC5,0xCC,0xCB,0xE6,0xE1,0xE8,0xEF,0xFA,0xFD,0xF4,0xF3
};

static const uint16_t CRC16_TABLE[256] = {
    0x0000,0x8005,0x800F,0x000A,0x801B,0x001E,0x0014,0x8011,
    0x8033,0x0036,0x003C,0x8039,0x0028,0x802D,0x8027,0x0022,
    0x8063,0x0066,0x006C,0x8069,0x0078,0x807D,0x8077,0x0072,
    0x0050,0x8055,0x805F,0x005A,0x804B,0x004E,0x0044,0x8041,
    0x80C3,0x00C6,0x00CC,0x80C9,0x00D8,0x80DD,0x80D7,0x00D2,
    0x00F0,0x80F5,0x80FF,0x00FA,0x80EB,0x00EE,0x00E4,0x80E1,
    0x00A0,0x80A5,0x80AF,0x00AA,0x80BB,0x00BE,0x00B4,0x80B1,
    0x8093,0x0096,0x009C,0x8099,0x0088,0x808D,0x8087,0x0082,
    0x8183,0x0186,0x018C,0x8189,0x0198,0x819D,0x8197,0x0192,
    0x01B0,0x81B5,0x81BF,0x01BA,0x81AB,0x01AE,0x01A4,0x81A1,
    0x01E0,0x81E5,0x81EF,0x01EA,0x81FB,0x01FE,0x01F4,0x81F1,
    0x81D3,0x01D6,0x01DC,0x81D9,0x01C8,0x81CD,0x81C7,0x01C2,
    0x0140,0x8145,0x814F,0x014A,0x815B,0x015E,0x0154,0x8151,
    0x8173,0x0176,0x017C,0x8179,0x0168,0x816D,0x8167,0x0162,
    0x8123,0x0126,0x012C,0x8129,0x0138,0x813D,0x8137,0x0132,
    0x0110,0x8115,0x811F,0x011A,0x810B,0x010E,0x0104,0x8101,
    0x8303,0x0306,0x030C,0x8309,0x0318,0x831D,0x8317,0x0312,
    0x0330,0x8335,0x833F,0x033A,0x832B,0x032E,0x0324,0x8321,
    0x0360,0x8365,0x836F,0x036A,0x837B,0x037E,0x0374,0x8371,
    0x8353,0x0356,0x035C,0x8359,0x0348,0x834D,0x8347,0x0342,
    0x03C0,0x83C5,0x83CF,0x03CA,0x83DB,0x03DE,0x03D4,0x83D1,
    0x83F3,0x03F6,0x03FC,0x83F9,0x03E8,0x83ED,0x83E7,0x03E2,
    0x83A3,0x03A6,0x03AC,0x83A9,0x03B8,0x83BD,0x83B7,0x03B2,
    0x0390,0x8395,0x839F,0x039A,0x838B,0x038E,0x0384,0x8381,
    0x0280,0x8285,0x828F,0x028A,0x829B,0x029E,0x0294,0x8291,
    0x82B3,0x02B6,0x02BC,0x82B9,0x02A8,0x82AD,0x82A7,0x02A2,
    0x82E3,0x02E6,0x02EC,0x82E9,0x02F8,0x82FD,0x82F7,0x02F2,
    0x02D0,0x82D5,0x82DF,0x02DA,0x82CB,0x02CE,0x02C4,0x82C1,
    0x8243,0x0246,0x024C,0x8249,0x0258,0x825D,0x8257,0x0252,
    0x0270,0x8275,0x827F,0x027A,0x826B,0x026E,0x0264,0x8261,
    0x0220,0x8225,0x822F,0x022A,0x823B,0x023E,0x0234,0x8231,
    0x8213,0x0216,0x021C,0x8219,0x0208,0x820D,0x8207,0x0202
};

static const uint32_t SAMPLE_RATE_TABLE[16] = {
    0, 88200, 176400, 192000, 8000, 16000, 22050, 24000,
    32000, 44100, 48000, 96000, 0, 0, 0, 0
};

static const uint8_t BPS_TABLE[8] = {
    0, 8, 12, 0, 16, 20, 24, 32
};

static int refill_buf(FlacDecoder *d) {
    if (d->buf_pos > d->buf_len) {
        d->buf_pos = d->buf_len;
    }
    d->buf_file_start += (int64_t)d->buf_pos;
    size_t remain = d->buf_len - d->buf_pos;
    if (remain > 0 && d->buf_pos > 0) {
        memmove(d->buf, d->buf + d->buf_pos, remain);
    }
    d->buf_pos = 0;
    d->buf_len = remain;
    while (d->buf_len < READ_BUF_SIZE) {
        ssize_t n = read(d->fd, d->buf + d->buf_len, READ_BUF_SIZE - d->buf_len);
        if (n <= 0) break;
        d->buf_len += (size_t)n;
    }
    return d->buf_len > 0 ? 1 : 0;
}

static int seek_file(FlacDecoder *d, int64_t pos) {
    if (pos < 0) pos = 0;
    if (lseek(d->fd, (off_t)pos, SEEK_SET) < 0) return 0;
    d->buf_file_start = pos;
    d->buf_pos = 0;
    d->buf_len = 0;
    d->bitbuf = 0;
    d->bitcnt = 0;
    d->eof = 0;
    return 1;
}

static int64_t tell_byte_pos(const FlacDecoder *d) {
    return d->buf_file_start + (int64_t)d->buf_pos - (int64_t)(d->bitcnt >> 3);
}

static int ensure_bytes(FlacDecoder *d, size_t need) {
    if (d->buf_pos <= d->buf_len && d->buf_len - d->buf_pos >= need) return 1;
    refill_buf(d);
    return (d->buf_pos <= d->buf_len && d->buf_len - d->buf_pos >= need);
}

static int read_u8_raw(FlacDecoder *d, uint8_t *out) {
    if (d->buf_pos >= d->buf_len) {
        if (!refill_buf(d)) return 0;
    }
    *out = d->buf[d->buf_pos++];
    return 1;
}

static int read_bytes_raw(FlacDecoder *d, uint8_t *dst, size_t len) {
    size_t off = 0;
    while (off < len) {
        size_t avail = (d->buf_pos <= d->buf_len) ? (d->buf_len - d->buf_pos) : 0;
        if (avail == 0) {
            if (!refill_buf(d)) return 0;
            avail = d->buf_len - d->buf_pos;
        }
        size_t take = len - off;
        if (take > avail) take = avail;
        memcpy(dst + off, d->buf + d->buf_pos, take);
        d->buf_pos += take;
        off += take;
    }
    return 1;
}

static int skip_bytes_raw(FlacDecoder *d, int64_t len) {
    if (len <= 0) return 1;
    size_t avail = (d->buf_pos <= d->buf_len) ? (d->buf_len - d->buf_pos) : 0;
    if ((int64_t)avail >= len) {
        d->buf_pos += (size_t)len;
        return 1;
    }
    int64_t target = d->buf_file_start + (int64_t)d->buf_pos + len;
    return seek_file(d, target);
}

static inline void crc_feed_byte(FlacDecoder *d, uint8_t b) {
    d->crc8 = CRC8_TABLE[d->crc8 ^ b];
    d->crc16 = (uint16_t)((d->crc16 << 8) ^ CRC16_TABLE[((d->crc16 >> 8) ^ b) & 0xFF]);
}

static inline int fill_bits(FlacDecoder *d, int n) {
    while (d->bitcnt < n) {
        uint8_t b;
        if (!read_u8_raw(d, &b)) return 0;
        d->bitbuf = (d->bitbuf << 8) | b;
        d->bitcnt += 8;
        crc_feed_byte(d, b);
    }
    return 1;
}

static inline int read_bits_u(FlacDecoder *d, int n, uint64_t *out) {
    if (n == 0) {
        *out = 0;
        return 1;
    }
    if (n <= 56) {
        if (!fill_bits(d, n)) return 0;
        d->bitcnt -= n;
        *out = (d->bitbuf >> d->bitcnt) & ((1ULL << n) - 1ULL);
        return 1;
    }
    uint64_t hi = 0, lo = 0;
    int half = n - 32;
    if (!read_bits_u(d, half, &hi)) return 0;
    if (!read_bits_u(d, 32, &lo)) return 0;
    *out = (hi << 32) | lo;
    return 1;
}

static inline int read_bits_s(FlacDecoder *d, int n, int64_t *out) {
    uint64_t u = 0;
    if (!read_bits_u(d, n, &u)) return 0;
    if (n > 0 && n < 64) {
        uint64_t sign = 1ULL << (n - 1);
        if (u & sign) {
            u |= (~0ULL) << n;
        }
    }
    *out = (int64_t)u;
    return 1;
}

static inline int read_unary(FlacDecoder *d, uint32_t *out) {
    uint32_t count = 0;
    for (;;) {
        if (d->bitcnt == 0) {
            uint8_t b;
            if (!read_u8_raw(d, &b)) return 0;
            d->bitbuf = b;
            d->bitcnt = 8;
            d->crc16 = (uint16_t)((d->crc16 << 8) ^ CRC16_TABLE[((d->crc16 >> 8) ^ b) & 0xFF]);
        }
        uint64_t mask = (1ULL << d->bitcnt) - 1ULL;
        uint64_t bits = d->bitbuf & mask;
        if (bits != 0) {
            int pos = d->bitcnt - 1;
            while (((bits >> pos) & 1ULL) == 0) {
                pos--;
                count++;
            }
            d->bitcnt = pos;
            *out = count;
            return 1;
        }
        count += (uint32_t)d->bitcnt;
        d->bitcnt = 0;
        if (count > (1u << 24)) return 0;
    }
}

static inline void byte_align(FlacDecoder *d) {
    d->bitcnt &= ~7;
}

static int read_utf8_u64(FlacDecoder *d, uint64_t *out) {
    uint64_t b0 = 0;
    if (!read_bits_u(d, 8, &b0)) return 0;
    if ((b0 & 0x80) == 0) {
        *out = b0;
        return 1;
    }
    int extra = 0;
    uint64_t val = 0;
    if ((b0 & 0xE0) == 0xC0) { extra = 1; val = b0 & 0x1F; }
    else if ((b0 & 0xF0) == 0xE0) { extra = 2; val = b0 & 0x0F; }
    else if ((b0 & 0xF8) == 0xF0) { extra = 3; val = b0 & 0x07; }
    else if ((b0 & 0xFC) == 0xF8) { extra = 4; val = b0 & 0x03; }
    else if ((b0 & 0xFE) == 0xFC) { extra = 5; val = b0 & 0x01; }
    else if (b0 == 0xFE) { extra = 6; val = 0; }
    else return 0;

    for (int i = 0; i < extra; i++) {
        uint64_t bx = 0;
        if (!read_bits_u(d, 8, &bx)) return 0;
        if ((bx & 0xC0) != 0x80) return 0;
        val = (val << 6) | (bx & 0x3F);
    }
    *out = val;
    return 1;
}

static int ensure_frame_capacity(FlacDecoder *d, uint32_t channels, uint32_t blocksize) {
    if (channels == 0 || channels > MAX_CHANNELS) return 0;
    if (blocksize <= d->frame_block_cap && d->ch_buf[channels - 1] != NULL) return 1;
    uint32_t new_cap = blocksize < 4096 ? 4096 : blocksize;
    for (uint32_t c = 0; c < channels; c++) {
        int64_t *p = (int64_t *)realloc(d->ch_buf[c], (size_t)new_cap * sizeof(int64_t));
        if (!p) return 0;
        d->ch_buf[c] = p;
    }
    d->frame_block_cap = new_cap;
    return 1;
}

static int decode_residual(FlacDecoder *d, int64_t *out, uint32_t blocksize, uint32_t pred_order) {
    uint64_t method = 0, part_order = 0;
    if (!read_bits_u(d, 2, &method)) return 0;
    if (method > 1) return 0;
    if (!read_bits_u(d, 4, &part_order)) return 0;

    uint32_t num_parts = 1u << part_order;
    uint32_t part_size = blocksize >> part_order;
    if (part_size == 0 || (part_size * num_parts) != blocksize) return 0;
    if (part_size <= pred_order && pred_order > 0 && num_parts == 1) {
        if (blocksize < pred_order) return 0;
    }
    if (part_size < pred_order) return 0;

    int param_bits = (method == 0) ? 4 : 5;
    uint32_t escape_val = (method == 0) ? 15u : 31u;

    uint32_t idx = pred_order;
    for (uint32_t p = 0; p < num_parts; p++) {
        uint32_t n = part_size - (p == 0 ? pred_order : 0);
        uint64_t rice_param = 0;
        if (!read_bits_u(d, param_bits, &rice_param)) return 0;

        if ((uint32_t)rice_param == escape_val) {
            uint64_t raw_bps = 0;
            if (!read_bits_u(d, 5, &raw_bps)) return 0;
            if (raw_bps == 0) {
                for (uint32_t i = 0; i < n; i++) out[idx++] = 0;
            } else {
                for (uint32_t i = 0; i < n; i++) {
                    if (!read_bits_s(d, (int)raw_bps, &out[idx++])) return 0;
                }
            }
        } else {
            int k = (int)rice_param;
            for (uint32_t i = 0; i < n; i++) {
                uint32_t q = 0;
                uint64_t r = 0;
                if (!read_unary(d, &q)) return 0;
                if (k > 0) {
                    if (!read_bits_u(d, k, &r)) return 0;
                }
                uint64_t u = ((uint64_t)q << k) | r;
                int64_t val = (int64_t)(u >> 1) ^ -(int64_t)(u & 1ULL);
                out[idx++] = val;
            }
        }
    }
    return 1;
}

static int decode_subframe(FlacDecoder *d, uint32_t ch, uint32_t blocksize, uint32_t sub_bps) {
    uint64_t hdr = 0;
    if (!read_bits_u(d, 8, &hdr)) return 0;
    if ((hdr & 0x80) != 0) return 0; /* zero bit must be 0 */

    uint32_t stype = (uint32_t)((hdr >> 1) & 0x3F);
    uint32_t wasted = 0;
    if (hdr & 0x01) {
        uint32_t z = 0;
        if (!read_unary(d, &z)) return 0;
        wasted = z + 1;
        if (wasted >= sub_bps) return 0;
    }
    uint32_t eff_bps = sub_bps - wasted;
    int64_t *s = d->ch_buf[ch];

    if (stype == 0) {
        /* CONSTANT */
        int64_t cval = 0;
        if (!read_bits_s(d, (int)eff_bps, &cval)) return 0;
        for (uint32_t i = 0; i < blocksize; i++) s[i] = cval;
    } else if (stype == 1) {
        /* VERBATIM */
        for (uint32_t i = 0; i < blocksize; i++) {
            if (!read_bits_s(d, (int)eff_bps, &s[i])) return 0;
        }
    } else if (stype >= 8 && stype <= 12) {
        /* FIXED */
        uint32_t order = stype - 8;
        if (order > blocksize) return 0;
        for (uint32_t i = 0; i < order; i++) {
            if (!read_bits_s(d, (int)eff_bps, &s[i])) return 0;
        }
        if (!decode_residual(d, s, blocksize, order)) return 0;
        switch (order) {
            case 0:
                break;
            case 1:
                for (uint32_t i = 1; i < blocksize; i++) s[i] += s[i - 1];
                break;
            case 2:
                for (uint32_t i = 2; i < blocksize; i++) s[i] += 2 * s[i - 1] - s[i - 2];
                break;
            case 3:
                for (uint32_t i = 3; i < blocksize; i++) s[i] += 3 * s[i - 1] - 3 * s[i - 2] + s[i - 3];
                break;
            case 4:
                for (uint32_t i = 4; i < blocksize; i++) s[i] += 4 * s[i - 1] - 6 * s[i - 2] + 4 * s[i - 3] - s[i - 4];
                break;
        }
    } else if (stype >= 32) {
        /* LPC */
        uint32_t order = stype - 31;
        if (order > 32 || order > blocksize) return 0;
        for (uint32_t i = 0; i < order; i++) {
            if (!read_bits_s(d, (int)eff_bps, &s[i])) return 0;
        }
        uint64_t prec_u = 0;
        int64_t shift = 0;
        if (!read_bits_u(d, 4, &prec_u)) return 0;
        if (prec_u == 15) return 0;
        int prec = (int)prec_u + 1;
        if (!read_bits_s(d, 5, &shift)) return 0;
        if (shift < 0) return 0;

        int64_t coeff[32];
        for (uint32_t j = 0; j < order; j++) {
            if (!read_bits_s(d, prec, &coeff[j])) return 0;
        }
        if (!decode_residual(d, s, blocksize, order)) return 0;

        for (uint32_t i = order; i < blocksize; i++) {
            int64_t sum = 0;
            for (uint32_t j = 0; j < order; j++) {
                sum += coeff[j] * s[i - 1 - j];
            }
            s[i] += (sum >> shift);
        }
    } else {
        return 0;
    }

    if (wasted > 0) {
        for (uint32_t i = 0; i < blocksize; i++) {
            s[i] = (int64_t)((uint64_t)s[i] << wasted);
        }
    }
    return 1;
}

static int parse_metadata(FlacDecoder *d);
static int find_next_frame_sync(FlacDecoder *d);

static void reset_bitbuf_to_byte(FlacDecoder *d) {
    int full_bytes = d->bitcnt >> 3;
    if (full_bytes > 0 && d->buf_pos >= (size_t)full_bytes) {
        d->buf_pos -= (size_t)full_bytes;
    }
    d->bitcnt = 0;
    d->bitbuf = 0;
}

static int parse_frame_header(FlacDecoder *d, uint32_t *out_bs, uint32_t *out_sr,
                              uint32_t *out_ch_assign, uint32_t *out_channels,
                              uint32_t *out_bps, uint64_t *out_sample_no) {
    byte_align(d);
    reset_bitbuf_to_byte(d);
    d->crc8 = 0;
    d->crc16 = 0;

    uint64_t sync = 0;
    if (!read_bits_u(d, 16, &sync)) return 0;
    if ((sync & 0xFFFCULL) != 0xFFF8ULL) return 0;
    if ((sync & 0x0002ULL) != 0) return 0; /* reserved bit 15 must be 0 */
    uint32_t var_block = (uint32_t)(sync & 1ULL);

    uint64_t b2 = 0, b3 = 0;
    if (!read_bits_u(d, 8, &b2)) return 0;
    if (!read_bits_u(d, 8, &b3)) return 0;
    if ((b3 & 0x01ULL) != 0) return 0; /* reserved bit must be 0 */

    uint32_t bs_code = (uint32_t)((b2 >> 4) & 0x0F);
    uint32_t sr_code = (uint32_t)(b2 & 0x0F);
    uint32_t ch_assign = (uint32_t)((b3 >> 4) & 0x0F);
    uint32_t bps_code = (uint32_t)((b3 >> 1) & 0x07);

    if (bs_code == 0 || sr_code == 15 || ch_assign > 10 || bps_code == 3) return 0;

    uint64_t coded_num = 0;
    if (!read_utf8_u64(d, &coded_num)) return 0;

    uint32_t bs = 0;
    if (bs_code == 1) bs = 192;
    else if (bs_code >= 2 && bs_code <= 5) bs = 576u << (bs_code - 2);
    else if (bs_code == 6) {
        uint64_t v = 0;
        if (!read_bits_u(d, 8, &v)) return 0;
        bs = (uint32_t)v + 1;
    } else if (bs_code == 7) {
        uint64_t v = 0;
        if (!read_bits_u(d, 16, &v)) return 0;
        bs = (uint32_t)v + 1;
    } else {
        bs = 256u << (bs_code - 8);
    }

    uint32_t sr = SAMPLE_RATE_TABLE[sr_code];
    if (sr_code == 0) {
        sr = d->sample_rate;
    } else if (sr_code == 12) {
        uint64_t v = 0;
        if (!read_bits_u(d, 8, &v)) return 0;
        sr = (uint32_t)v * 1000u;
    } else if (sr_code == 13) {
        uint64_t v = 0;
        if (!read_bits_u(d, 16, &v)) return 0;
        sr = (uint32_t)v;
    } else if (sr_code == 14) {
        uint64_t v = 0;
        if (!read_bits_u(d, 16, &v)) return 0;
        sr = (uint32_t)v * 10u;
    }

    uint32_t bps = (bps_code == 0) ? d->bps : BPS_TABLE[bps_code];
    uint32_t channels = (ch_assign < 8) ? (ch_assign + 1) : 2;
    if (sr == 0 || bps == 0 || bs == 0 || bs > 65535) return 0;

    uint8_t expected_crc = d->crc8;
    uint64_t actual_crc = 0;
    if (!read_bits_u(d, 8, &actual_crc)) return 0;
    if ((uint8_t)actual_crc != expected_crc) return 0;

    *out_bs = bs;
    *out_sr = sr;
    *out_ch_assign = ch_assign;
    *out_channels = channels;
    *out_bps = bps;
    if (var_block) {
        *out_sample_no = coded_num;
    } else {
        uint32_t nom_bs = d->min_blocksize ? d->min_blocksize : bs;
        *out_sample_no = coded_num * (uint64_t)nom_bs;
    }
    return 1;
}

static int find_next_frame_sync(FlacDecoder *d) {
    byte_align(d);
    reset_bitbuf_to_byte(d);
    while (ensure_bytes(d, 8)) {
        size_t avail = d->buf_len - d->buf_pos;
        const uint8_t *p = d->buf + d->buf_pos;
        size_t limit = avail - 7;
        int resynced = 0;
        for (size_t i = 0; i < limit; i++) {
            if (p[i] == 0xFF && (p[i + 1] & 0xFE) == 0xF8) {
                d->buf_pos += i;
                int64_t save_pos = tell_byte_pos(d);
                uint32_t bs, sr, cha, ch, bps;
                uint64_t sno;
                if (parse_frame_header(d, &bs, &sr, &cha, &ch, &bps, &sno)) {
                    if ((d->sample_rate == 0 || sr == d->sample_rate) &&
                        (d->channels == 0 || ch == d->channels)) {
                        seek_file(d, save_pos);
                        return 1;
                    }
                }
                seek_file(d, save_pos + 1);
                resynced = 1;
                break;
            }
        }
        if (resynced) continue;
        if (d->buf_len >= 8 && d->buf_pos < d->buf_len - 7 &&
            !(d->buf[d->buf_pos] == 0xFF && (d->buf[d->buf_pos + 1] & 0xFE) == 0xF8)) {
            d->buf_pos += limit;
        }
    }
    return 0;
}

static int decode_next_frame(FlacDecoder *d) {
    if (d->eof) return 0;

    for (int tries = 0; tries < 64; tries++) {
        int64_t frame_start = tell_byte_pos(d);
        uint32_t bs = 0, sr = 0, ch_assign = 0, channels = 0, bps = 0;
        uint64_t sample_no = 0;

        if (!parse_frame_header(d, &bs, &sr, &ch_assign, &channels, &bps, &sample_no)) {
            seek_file(d, frame_start);
            if (!find_next_frame_sync(d)) {
                d->eof = 1;
                return 0;
            }
            continue;
        }

        if (!ensure_frame_capacity(d, channels, bs)) return -1;

        int ok = 1;
        for (uint32_t c = 0; c < channels; c++) {
            uint32_t sub_bps = bps;
            if ((ch_assign == 8 && c == 1) ||
                (ch_assign == 9 && c == 0) ||
                (ch_assign == 10 && c == 1)) {
                sub_bps += 1;
            }
            if (!decode_subframe(d, c, bs, sub_bps)) {
                ok = 0;
                break;
            }
        }

        if (!ok) {
            seek_file(d, frame_start + 1);
            if (!find_next_frame_sync(d)) {
                d->eof = 1;
                return 0;
            }
            continue;
        }

        byte_align(d);
        uint16_t expected_crc16 = d->crc16;
        uint64_t crc16 = 0;
        if (!read_bits_u(d, 16, &crc16)) {
            d->eof = 1;
            return 0;
        }
        if ((uint16_t)crc16 != expected_crc16) {
            seek_file(d, frame_start + 1);
            if (!find_next_frame_sync(d)) {
                d->eof = 1;
                return 0;
            }
            continue;
        }

        /* Channel decorrelation */
        if (ch_assign == 8 && channels == 2) {
            int64_t *l = d->ch_buf[0];
            int64_t *s = d->ch_buf[1];
            for (uint32_t i = 0; i < bs; i++) s[i] = l[i] - s[i];
        } else if (ch_assign == 9 && channels == 2) {
            int64_t *s = d->ch_buf[0];
            int64_t *r = d->ch_buf[1];
            for (uint32_t i = 0; i < bs; i++) s[i] = s[i] + r[i];
        } else if (ch_assign == 10 && channels == 2) {
            int64_t *m = d->ch_buf[0];
            int64_t *s = d->ch_buf[1];
            for (uint32_t i = 0; i < bs; i++) {
                int64_t mid = (int64_t)((uint64_t)m[i] << 1) | (s[i] & 1LL);
                int64_t side = s[i];
                m[i] = (mid + side) >> 1;
                s[i] = (mid - side) >> 1;
            }
        }

        d->frame_samples = bs;
        d->frame_channels = channels;
        d->frame_bps = bps;
        d->frame_rate = sr;
        d->current_sample = sample_no;
        return 1;
    }

    d->eof = 1;
    return 0;
}

/* ---------------- Resampler + TPDF Dither ---------------- */

static inline int32_t to_q29(int64_t s, uint32_t bps) {
    if (bps <= 30) {
        return (int32_t)((uint64_t)s << (30 - bps));
    } else {
        int shift = (int)(bps - 30);
        int64_t half = 1LL << (shift - 1);
        return (int32_t)((s + half) >> shift);
    }
}

static void reset_resampler(FlacDecoder *d) {
    retro_resampler_reset(&d->resampler);
    d->raw_pos = 0;
    d->frame_samples = 0;
}

static int process_decoded_frame(FlacDecoder *d) {
    uint32_t n = d->frame_samples;
    uint32_t ch = d->frame_channels;
    uint32_t bps = d->frame_bps;
    uint32_t sr = d->frame_rate;
    uint32_t out_sr = d->resampler.out_rate;
    int do_dither = (bps > 16 || sr != out_sr) ? 1 : 0;

    uint32_t max_out = (uint32_t)retro_udiv64((uint64_t)n * out_sr, sr) + 16u;
    if (!retro_resampler_ensure_space(&d->resampler, max_out)) return 0;

    const int64_t *src_l = d->ch_buf[0];
    const int64_t *src_r = (ch >= 2) ? d->ch_buf[1] : d->ch_buf[0];

    /* Fast path: 16-bit at exact target sample rate stereo/mono */
    if (sr == out_sr && bps == 16 && ch <= 2) {
        uint32_t base = (d->resampler.stage_head + d->resampler.stage_count) * 2;
        for (uint32_t i = 0; i < n; i++) {
            int16_t l = (int16_t)src_l[i];
            int16_t r = (int16_t)src_r[i];
            d->resampler.stage_pcm[base + i * 2] = l;
            d->resampler.stage_pcm[base + i * 2 + 1] = r;
        }
        d->resampler.stage_count += n;
        return 1;
    }

    for (uint32_t i = 0; i < n; i++) {
        int32_t l = to_q29(src_l[i], bps);
        int32_t r = to_q29(src_r[i], bps);

        if (ch > 2) {
            int64_t sum_l = l, sum_r = r;
            if (ch >= 4) {
                int32_t c_ch = to_q29(d->ch_buf[2][i], bps);
                sum_l += (c_ch >> 1);
                sum_r += (c_ch >> 1);
            }
            l = (int32_t)(sum_l >> 1);
            r = (int32_t)(sum_r >> 1);
        }

        retro_resampler_push_frame_q29(&d->resampler, l, r, sr, do_dither);
    }
    return 1;
}

/* ---------------- Metadata & Seeking ---------------- */

static int parse_metadata(FlacDecoder *d) {
    uint8_t magic[4];
    if (!read_bytes_raw(d, magic, 4)) return 0;

    /* Skip optional prepended ID3v2 tag */
    if (magic[0] == 'I' && magic[1] == 'D' && magic[2] == '3') {
        uint8_t rest[6];
        if (!read_bytes_raw(d, rest, 6)) return 0;
        int64_t id3_size = ((int64_t)(rest[2] & 0x7F) << 21) |
                           ((int64_t)(rest[3] & 0x7F) << 14) |
                           ((int64_t)(rest[4] & 0x7F) << 7) |
                           ((int64_t)(rest[5] & 0x7F));
        if (rest[1] & 0x10) id3_size += 10;
        if (!skip_bytes_raw(d, id3_size)) return 0;
        if (!read_bytes_raw(d, magic, 4)) return 0;
    }

    if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
        return 0;
    }

    int got_streaminfo = 0;
    for (;;) {
        uint8_t bh[4];
        if (!read_bytes_raw(d, bh, 4)) return 0;
        int is_last = (bh[0] >> 7) & 1;
        uint8_t btype = bh[0] & 0x7F;
        uint32_t blen = ((uint32_t)bh[1] << 16) | ((uint32_t)bh[2] << 8) | (uint32_t)bh[3];

        if (btype == 0 && blen >= 34) {
            uint8_t si[34];
            if (!read_bytes_raw(d, si, 34)) return 0;
            d->min_blocksize = ((uint32_t)si[0] << 8) | si[1];
            d->max_blocksize = ((uint32_t)si[2] << 8) | si[3];
            d->sample_rate = ((uint32_t)si[10] << 12) | ((uint32_t)si[11] << 4) | ((uint32_t)si[12] >> 4);
            d->channels = ((si[12] >> 1) & 0x07) + 1;
            d->bps = (((uint32_t)(si[12] & 0x01) << 4) | ((uint32_t)si[13] >> 4)) + 1;
            d->total_samples = ((uint64_t)(si[13] & 0x0F) << 32) |
                               ((uint64_t)si[14] << 24) |
                               ((uint64_t)si[15] << 16) |
                               ((uint64_t)si[16] << 8) |
                               (uint64_t)si[17];
            if (blen > 34 && !skip_bytes_raw(d, (int64_t)(blen - 34))) return 0;
            got_streaminfo = 1;
        } else if (btype == 3 && blen >= 18) {
            uint32_t cnt = (uint32_t)retro_udiv64(blen, 18);
            SeekPoint *pts = (SeekPoint *)calloc(cnt, sizeof(SeekPoint));
            uint32_t valid = 0;
            for (uint32_t i = 0; i < cnt; i++) {
                uint8_t sp[18];
                if (!read_bytes_raw(d, sp, 18)) { free(pts); return 0; }
                uint64_t sno = 0, off = 0;
                for (int j = 0; j < 8; j++) sno = (sno << 8) | sp[j];
                for (int j = 0; j < 8; j++) off = (off << 8) | sp[8 + j];
                uint16_t fs = (uint16_t)(((uint16_t)sp[16] << 8) | sp[17]);
                if (pts && sno != 0xFFFFFFFFFFFFFFFFULL) {
                    pts[valid].sample_number = sno;
                    pts[valid].stream_offset = off;
                    pts[valid].frame_samples = fs;
                    valid++;
                }
            }
            if (pts) {
                free(d->seek_points);
                d->seek_points = pts;
                d->seek_count = valid;
            }
            uint32_t rem = blen - cnt * 18;
            if (rem > 0 && !skip_bytes_raw(d, rem)) return 0;
        } else {
            if (!skip_bytes_raw(d, (int64_t)blen)) return 0;
        }

        if (is_last) break;
    }

    d->audio_offset = tell_byte_pos(d);
    return got_streaminfo && d->sample_rate > 0 && d->channels > 0 && d->bps > 0;
}

static int seek_to_sample(FlacDecoder *d, uint64_t target) {
    if (d->total_samples > 0 && target >= d->total_samples) {
        target = d->total_samples > 1 ? d->total_samples - 1 : 0;
    }
    reset_resampler(d);
    d->eof = 0;

    if (target == 0) {
        d->current_sample = 0;
        return seek_file(d, d->audio_offset);
    }

    int64_t lo_off = d->audio_offset;
    int64_t hi_off = d->file_size;
    uint64_t lo_sample = 0;
    uint64_t hi_sample = d->total_samples;

    if (d->seek_count > 0 && d->seek_points) {
        for (uint32_t i = 0; i < d->seek_count; i++) {
            uint64_t s = d->seek_points[i].sample_number;
            int64_t o = d->audio_offset + (int64_t)d->seek_points[i].stream_offset;
            if (s <= target && o < d->file_size) {
                lo_sample = s;
                lo_off = o;
            } else if (s > target) {
                hi_sample = s;
                if (o <= d->file_size) hi_off = o;
                break;
            }
        }
    }

    /* Binary search if span is large */
    if (hi_sample > lo_sample && (hi_off - lo_off) > 65536) {
        for (int iter = 0; iter < 12 && (hi_off - lo_off) > 32768; iter++) {
            uint64_t s_span = hi_sample - lo_sample;
            uint64_t s_rel = target - lo_sample;
            while (s_span > (1ULL << 24)) {
                s_span >>= 1;
                s_rel >>= 1;
            }
            if (s_span == 0) break;
            int64_t mid = lo_off + (int64_t)retro_udiv64((uint64_t)(hi_off - lo_off) * s_rel, s_span);
            if (mid <= lo_off) mid = lo_off + 4096;
            if (mid >= hi_off) mid = hi_off - 4096;
            if (mid <= lo_off) break;

            seek_file(d, mid);
            if (!find_next_frame_sync(d)) {
                hi_off = mid;
                continue;
            }
            int64_t fpos = tell_byte_pos(d);
            uint32_t bs, sr, cha, ch, bps;
            uint64_t sno;
            if (!parse_frame_header(d, &bs, &sr, &cha, &ch, &bps, &sno)) {
                hi_off = mid;
                continue;
            }
            if (sno <= target) {
                lo_off = fpos;
                lo_sample = sno;
                if (sno + bs > target) break;
            } else {
                hi_off = fpos;
                hi_sample = sno;
            }
        }
    }

    seek_file(d, lo_off);
    if (!find_next_frame_sync(d)) {
        seek_file(d, d->audio_offset);
        return 0;
    }

    /* Decode frames forward until we reach the frame containing `target` */
    for (int step = 0; step < 512; step++) {
        int r = decode_next_frame(d);
        if (r <= 0) break;
        if (d->current_sample + d->frame_samples > target) {
            uint32_t skip_in = (target > d->current_sample) ? (uint32_t)(target - d->current_sample) : 0;
            d->raw_pos = (skip_in < d->frame_samples) ? skip_in : d->frame_samples;
            if (!d->raw_mode) {
                if (!process_decoded_frame(d)) return 0;
                if (skip_in > 0 && d->frame_rate > 0) {
                    uint32_t out_sr = d->resampler.out_rate;
                    uint32_t skip_out = (uint32_t)retro_udiv64((uint64_t)skip_in * out_sr, d->frame_rate);
                    if (skip_out < d->resampler.stage_count) {
                        d->resampler.stage_head += skip_out;
                        d->resampler.stage_count -= skip_out;
                    } else {
                        d->resampler.stage_head = 0;
                        d->resampler.stage_count = 0;
                    }
                }
            }
            d->current_sample = target;
            return 1;
        }
    }
    return 1;
}

/* ---------------- JNI Exports ---------------- */

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeOpen(JNIEnv *env, jclass cls, jstring jpath) {
    (void)cls;
    if (!jpath) return 0;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!path) return 0;

    int fd = open(path, O_RDONLY);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (fd < 0) return 0;

    off_t fsz = lseek(fd, 0, SEEK_END);
    if (fsz <= 0 || lseek(fd, 0, SEEK_SET) < 0) {
        close(fd);
        return 0;
    }

    FlacDecoder *d = (FlacDecoder *)calloc(1, sizeof(FlacDecoder));
    if (!d) {
        close(fd);
        return 0;
    }
    d->fd = fd;
    d->file_size = (int64_t)fsz;
    retro_resampler_init(&d->resampler, 44100u);
    d->buf = (uint8_t *)malloc(READ_BUF_SIZE);
    if (!d->buf) {
        close(fd);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return 0;
    }

    if (!parse_metadata(d)) {
        close(d->fd);
        free(d->buf);
        free(d->seek_points);
        retro_resampler_destroy(&d->resampler);
        free(d);
        return 0;
    }

    return (jlong)(intptr_t)d;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeSetOutputConfig(
        JNIEnv *env, jclass cls, jlong h, jboolean rawMode, jint outSampleRate) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    if (!d) return;
    d->raw_mode = rawMode ? 1 : 0;
    retro_resampler_set_out_rate(&d->resampler, outSampleRate > 0 ? (uint32_t)outSampleRate : 44100u);
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeGetSampleRate(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    return d ? (jint)d->sample_rate : 0;
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeGetBitsPerSample(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    return d ? (jint)d->bps : 0;
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeGetChannels(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    return d ? (jint)d->channels : 0;
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeGetTotalSamples(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    return d ? (jlong)d->total_samples : 0;
}

JNIEXPORT jlong JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeGetCurrentSample(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    return d ? (jlong)d->current_sample : 0;
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeReadPcm(JNIEnv *env, jclass cls, jlong h,
                                                      jshortArray jout, jint maxStereoFrames) {
    (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    if (!d || !jout || maxStereoFrames <= 0) return -1;

    jsize arrLen = (*env)->GetArrayLength(env, jout);
    if (arrLen < maxStereoFrames * 2) return -1;

    d->raw_mode = 0;

    while (d->resampler.stage_count == 0 && !d->eof) {
        int r = decode_next_frame(d);
        if (r < 0) return -1;
        if (r == 0) break;
        if (!process_decoded_frame(d)) return -1;
        d->current_sample += d->frame_samples;
    }

    if (d->resampler.stage_count == 0) return 0; /* EOF */

    uint32_t take = d->resampler.stage_count;
    if (take > (uint32_t)maxStereoFrames) take = (uint32_t)maxStereoFrames;

    (*env)->SetShortArrayRegion(env, jout, 0, (jsize)(take * 2),
                                (const jshort *)(d->resampler.stage_pcm + d->resampler.stage_head * 2));
    d->resampler.stage_head += take;
    d->resampler.stage_count -= take;
    if (d->resampler.stage_count == 0) d->resampler.stage_head = 0;

    return (jint)take;
}

static inline int16_t scale_sample_to_i16(int64_t s, uint32_t bps) {
    int64_t v;
    if (bps == 16) v = s;
    else if (bps < 16) v = (int64_t)((uint64_t)s << (16 - bps));
    else v = s >> (bps - 16);
    if (v > 32767) return 32767;
    if (v < -32768) return -32768;
    return (int16_t)v;
}

static inline int32_t scale_sample_to_i24(int64_t s, uint32_t bps) {
    int64_t v;
    if (bps == 24) v = s;
    else if (bps < 24) v = (int64_t)((uint64_t)s << (24 - bps));
    else v = s >> (bps - 24);
    if (v > 8388607LL) return 8388607;
    if (v < -8388608LL) return -8388608;
    return (int32_t)v;
}

static inline int32_t scale_sample_to_i32(int64_t s, uint32_t bps) {
    int64_t v = (bps >= 32) ? s : (int64_t)((uint64_t)s << (32 - bps));
    if (v > (int64_t)INT32_MAX) return INT32_MAX;
    if (v < (int64_t)INT32_MIN) return INT32_MIN;
    return (int32_t)v;
}

static inline float scale_sample_to_f32(int64_t s, uint32_t bps) {
    uint32_t shift = (bps > 1 && bps <= 32) ? (bps - 1) : 15;
    double denom = (double)(1ULL << shift);
    float f = (float)((double)s / denom);
    if (f > 1.0f) return 1.0f;
    if (f < -1.0f) return -1.0f;
    return f;
}

JNIEXPORT jint JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeReadNativePcm(
        JNIEnv *env, jclass cls, jlong h, jbyteArray jout, jint maxStereoFrames, jint outFormat) {
    (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    if (!d || !jout || maxStereoFrames <= 0) return -1;

    uint32_t bpf;
    if (outFormat == RAW_FMT_PCM_16) bpf = 4;
    else if (outFormat == RAW_FMT_PCM_24_PACKED) bpf = 6;
    else if (outFormat == RAW_FMT_PCM_32 || outFormat == RAW_FMT_PCM_FLOAT) bpf = 8;
    else return -1;

    jsize arrLen = (*env)->GetArrayLength(env, jout);
    if ((size_t)arrLen < (size_t)maxStereoFrames * (size_t)bpf) return -1;

    d->raw_mode = 1;

    while (d->raw_pos >= d->frame_samples && !d->eof) {
        int r = decode_next_frame(d);
        if (r < 0) return -1;
        if (r == 0) break;
        d->raw_pos = 0;
    }

    if (d->raw_pos >= d->frame_samples) return 0; /* EOF */

    uint32_t avail = d->frame_samples - d->raw_pos;
    uint32_t take = avail < (uint32_t)maxStereoFrames ? avail : (uint32_t)maxStereoFrames;
    size_t needBytes = (size_t)take * (size_t)bpf;

    if (needBytes > d->raw_stage_cap) {
        uint8_t *nb = (uint8_t *)realloc(d->raw_stage, needBytes);
        if (!nb) return -1;
        d->raw_stage = nb;
        d->raw_stage_cap = needBytes;
    }

    uint32_t ch = d->frame_channels;
    uint32_t bps = d->frame_bps;
    const int64_t *src_l = d->ch_buf[0];
    const int64_t *src_r = (ch >= 2) ? d->ch_buf[1] : d->ch_buf[0];
    uint8_t *dst = d->raw_stage;

    for (uint32_t i = 0; i < take; i++) {
        uint32_t idx = d->raw_pos + i;
        int64_t sl = src_l[idx];
        int64_t sr = src_r[idx];
        if (ch > 2) {
            if (ch >= 4) {
                int64_t sc = d->ch_buf[2][idx];
                sl = (sl + (sc >> 1)) >> 1;
                sr = (sr + (sc >> 1)) >> 1;
            } else {
                sl >>= 1;
                sr >>= 1;
            }
        }

        if (outFormat == RAW_FMT_PCM_16) {
            uint16_t ul = (uint16_t)scale_sample_to_i16(sl, bps);
            uint16_t ur = (uint16_t)scale_sample_to_i16(sr, bps);
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)(ur & 0xFF);
            dst[3] = (uint8_t)((ur >> 8) & 0xFF);
            dst += 4;
        } else if (outFormat == RAW_FMT_PCM_24_PACKED) {
            uint32_t ul = (uint32_t)scale_sample_to_i24(sl, bps);
            uint32_t ur = (uint32_t)scale_sample_to_i24(sr, bps);
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)((ul >> 16) & 0xFF);
            dst[3] = (uint8_t)(ur & 0xFF);
            dst[4] = (uint8_t)((ur >> 8) & 0xFF);
            dst[5] = (uint8_t)((ur >> 16) & 0xFF);
            dst += 6;
        } else if (outFormat == RAW_FMT_PCM_32) {
            uint32_t ul = (uint32_t)scale_sample_to_i32(sl, bps);
            uint32_t ur = (uint32_t)scale_sample_to_i32(sr, bps);
            dst[0] = (uint8_t)(ul & 0xFF);
            dst[1] = (uint8_t)((ul >> 8) & 0xFF);
            dst[2] = (uint8_t)((ul >> 16) & 0xFF);
            dst[3] = (uint8_t)((ul >> 24) & 0xFF);
            dst[4] = (uint8_t)(ur & 0xFF);
            dst[5] = (uint8_t)((ur >> 8) & 0xFF);
            dst[6] = (uint8_t)((ur >> 16) & 0xFF);
            dst[7] = (uint8_t)((ur >> 24) & 0xFF);
            dst += 8;
        } else {
            float fl = scale_sample_to_f32(sl, bps);
            float fr = scale_sample_to_f32(sr, bps);
            memcpy(dst, &fl, 4);
            memcpy(dst + 4, &fr, 4);
            dst += 8;
        }
    }

    (*env)->SetByteArrayRegion(env, jout, 0, (jsize)needBytes, (const jbyte *)d->raw_stage);
    d->raw_pos += take;
    d->current_sample += take;
    return (jint)take;
}

JNIEXPORT jboolean JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeSeekSample(JNIEnv *env, jclass cls, jlong h, jlong targetSample) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    if (!d || targetSample < 0) return JNI_FALSE;
    return seek_to_sample(d, (uint64_t)targetSample) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_retrocorner_player_NativeFlacDecoder_nativeClose(JNIEnv *env, jclass cls, jlong h) {
    (void)env; (void)cls;
    FlacDecoder *d = (FlacDecoder *)(intptr_t)h;
    if (!d) return;
    if (d->fd >= 0) close(d->fd);
    free(d->buf);
    free(d->seek_points);
    retro_resampler_destroy(&d->resampler);
    free(d->raw_stage);
    for (int i = 0; i < MAX_CHANNELS; i++) {
        free(d->ch_buf[i]);
    }
    free(d);
}
