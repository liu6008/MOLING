package com.autopilot.app.tts;

import java.util.Locale;

public final class SecMsGecV2 {

    private static final String TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final double WIN_EPOCH = 11644473600.0;
    private static final long U32 = 0xFFFFFFFFL;

    private static final long[] SHA256_INITIAL = {
            0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
            0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L
    };

    private static final long[] SHA256_STATE = {
            0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
            0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L
    };

    private static final long[] SHA256_SCHEDULE = {
            0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
            0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
            0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
            0xD258B060L, 0x72766564L
    };

    private static final long[] ROUND_CONSTANTS = {
            0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L,
            0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
            0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L,
            0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
            0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL,
            0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
            0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L,
            0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
            0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L,
            0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
            0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L,
            0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
            0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L,
            0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
            0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L,
            0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L
    };

    private static final long SHA256_ADJUSTMENT = 0xC9DC06A7L;
    private static final long SIGMA0_ADJUSTMENT = 0x059C0B80L;
    private static final long SIGMA1_ADJUSTMENT = 0x000B92C0L;

    private static final long[] BLOCK_CONSTANTS = buildBlockConstants();

    private static final long[][] CS64_COEFFICIENTS = {
            {0xE82E91B1L, 0xB32700D0L}, {0x44DE24C6L, 0x88DFF51DL},
            {0x3BEB65BCL, 0x29514038L}, {0xC89C5933L, 0xB328CBDFL},
            {0x8D1EC211L, 0xD405B4D5L}, {0x314EF5D5L, 0x26E55F3CL},
            {0xE92491B1L, 0x607801C6L}, {0xF0A5B9D5L, 0x82B2C1FBL},
            {0x06064CF3L, 0xFA51A3DAL}, {0xDA79FA60L, 0x207CC464L},
            {0xBED20560L, 0x3C3C74F3L}, {0x89F9C9F8L, 0xD2D14B61L},
            {0x35FA38C6L, 0xBB04A2C1L}, {0xCB49E3C6L, 0xC5626167L}
    };
    private static final long CS64_FACTOR = 0x82893933L;
    private static final long CS64_ADJUSTMENT0 = 0xF2F90B1AL;
    private static final long CS64_ADJUSTMENT1 = 0x0B1A0000L;

    private SecMsGecV2() {}

    private static long[] buildBlockConstants() {
        long[] out = new long[64];
        System.arraycopy(ROUND_CONSTANTS, 0, out, 0, 14);
        out[14] = SHA256_ADJUSTMENT;
        System.arraycopy(ROUND_CONSTANTS, 15, out, 15, 64 - 15);
        return out;
    }

    public static String generate(double unixSeconds) {
        double ticks = unixSeconds + WIN_EPOCH;
        ticks -= ticks % 300.0;
        ticks *= 10_000_000.0;
        String strToHash = String.format(Locale.US, "%.0f", ticks) + TRUSTED_TOKEN;
        byte[] src = strToHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] digest = sha256Digest(src);
        long[] cs64 = cs64Digest(src, digest);

        String cs64Hex = leHex(cs64[0]) + leHex(cs64[1]);
        String shaHex = toHexUpper(digest);
        return cs64Hex + "-" + shaHex;
    }

    private static String leHex(long word) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 4; i++) {
            int v = (int) ((word >>> (8 * i)) & 0xFF);
            sb.append(hex[v >>> 4]).append(hex[v & 0x0F]);
        }
        return sb.toString();
    }

    public static String generate() {
        return generate(System.currentTimeMillis() / 1000.0);
    }

    private static String toHexUpper(byte[] bytes) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int v = b & 0xFF;
            sb.append(hex[v >>> 4]).append(hex[v & 0x0F]);
        }
        return sb.toString();
    }

    private static long rol16(long v) {
        v &= U32;
        return ((v << 16) | (v >>> 16)) & U32;
    }

    private static long sigma0(long v) {
        return ((v >>> 7) ^ (v << 25) ^ (v >>> 18) ^ (v << 14) ^ (v >>> 3)) & U32;
    }

    private static long sigma1(long v) {
        return ((v >>> 17) ^ (v << 15) ^ (v >>> 19) ^ (v << 13) ^ (v >>> 10)) & U32;
    }

    private static long[] sha256Rounds(long[] state, long[] words, int firstRound) {
        long a = state[0], b = state[1], c = state[2], d = state[3];
        long e = state[4], f = state[5], g = state[6], h = state[7];
        long[] constants = (firstRound == 14) ? BLOCK_CONSTANTS : ROUND_CONSTANTS;
        int aligned = Math.min(64, ((firstRound + 7) / 8) * 8);

        for (int index = firstRound; index < aligned; index++) {
            long rotE = e * 0x100000001L;
            long rotA = a * 0x100000001L;
            long t1 = h
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (g ^ (e & (f ^ g)))
                    + constants[index]
                    + words[index];
            long t2 = ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((a & b) | (c & (a | b)));
            long na = (t1 + t2) & U32;
            long ne = (d + t1) & U32;

            h = g; g = f; f = e; e = ne; d = c; c = b; b = a; a = na;
        }

        for (int index = aligned; index < 64; index += 8) {
            long rotE = e * 0x100000001L;
            long rotA = a * 0x100000001L;
            long t1 = h
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (g ^ (e & (f ^ g)))
                    + constants[index]
                    + words[index];
            d = (d + t1) & U32;
            h = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((a & b) | (c & (a | b)))) & U32;

            rotE = d * 0x100000001L;
            rotA = h * 0x100000001L;
            t1 = g
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (f ^ (d & (e ^ f)))
                    + constants[index + 1]
                    + words[index + 1];
            c = (c + t1) & U32;
            g = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((h & a) | (b & (h | a)))) & U32;

            rotE = c * 0x100000001L;
            rotA = g * 0x100000001L;
            t1 = f
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (e ^ (c & (d ^ e)))
                    + constants[index + 2]
                    + words[index + 2];
            b = (b + t1) & U32;
            f = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((g & h) | (a & (g | h)))) & U32;

            rotE = b * 0x100000001L;
            rotA = f * 0x100000001L;
            t1 = e
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (d ^ (b & (c ^ d)))
                    + constants[index + 3]
                    + words[index + 3];
            a = (a + t1) & U32;
            e = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((f & g) | (h & (f | g)))) & U32;

            rotE = a * 0x100000001L;
            rotA = e * 0x100000001L;
            t1 = d
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (c ^ (a & (b ^ c)))
                    + constants[index + 4]
                    + words[index + 4];
            h = (h + t1) & U32;
            d = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((e & f) | (g & (e | f)))) & U32;

            rotE = h * 0x100000001L;
            rotA = d * 0x100000001L;
            t1 = c
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (b ^ (h & (a ^ b)))
                    + constants[index + 5]
                    + words[index + 5];
            g = (g + t1) & U32;
            c = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((d & e) | (f & (d | e)))) & U32;

            rotE = g * 0x100000001L;
            rotA = c * 0x100000001L;
            t1 = b
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (a ^ (g & (h ^ a)))
                    + constants[index + 6]
                    + words[index + 6];
            f = (f + t1) & U32;
            b = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((c & d) | (e & (c | d)))) & U32;

            rotE = f * 0x100000001L;
            rotA = b * 0x100000001L;
            t1 = a
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (h ^ (f & (g ^ h)))
                    + constants[index + 7]
                    + words[index + 7];
            e = (e + t1) & U32;
            a = (t1
                    + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22))
                    + ((b & c) | (d & (b | c)))) & U32;
        }
        return new long[]{a, b, c, d, e, f, g, h};
    }

    private static void expandSha256Schedule(long[] words, int firstWord) {
        for (int index = firstWord; index < 64; index++) {
            long x = words[index - 2];
            long y = words[index - 15];
            long s1 = (x >>> 17) ^ (x << 15) ^ (x >>> 19) ^ (x << 13) ^ (x >>> 10);
            long s0 = (y >>> 7) ^ (y << 25) ^ (y >>> 18) ^ (y << 14) ^ (y >>> 3);
            words[index] = (s1 + words[index - 7] + s0 + words[index - 16]) & U32;
        }
    }

    private static long[] sha256Init(byte[] data) {
        long[] words = new long[64];
        words[14] = ((long) (data[0] & 0xFF) << 16)
                | ((long) (data[1] & 0xFF) << 8)
                | (long) (data[2] & 0xFF);
        words[15] = ((long) (data[3] & 0xFF) << 24)
                | ((long) (data[4] & 0xFF) << 16)
                | ((long) (data[5] & 0xFF) << 8)
                | (long) (data[6] & 0xFF);

        for (int index = 16; index < 30; index++) {
            long value = SHA256_SCHEDULE[index - 16];
            if (index - 2 >= 14) {
                value += (index == 16)
                        ? (sigma1(words[index - 2]) ^ SIGMA1_ADJUSTMENT)
                        : sigma1(words[index - 2]);
            }
            if (index - 7 >= 14) value += words[index - 7];
            if (index - 15 >= 14) {
                value += (index == 29)
                        ? (sigma0(words[index - 15]) ^ SIGMA0_ADJUSTMENT)
                        : sigma0(words[index - 15]);
            }
            words[index] = value & U32;
        }

        words[30] = (sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14]
                + SHA256_ADJUSTMENT - ROUND_CONSTANTS[14]) & U32;

        expandSha256Schedule(words, 31);
        long[] working = sha256Rounds(SHA256_STATE, words, 14);
        long[] out = new long[8];
        for (int i = 0; i < 8; i++) out[i] = (SHA256_INITIAL[i] + working[i]) & U32;
        return out;
    }

    private static byte[] sha256Digest(byte[] data) {
        if (data.length < 7) throw new IllegalArgumentException("Token salt must contain at least seven bytes");
        int length = 57 + data.length;
        int padLen = Math.floorMod(55 - length, 64);
        byte[] padded = new byte[(data.length - 7) + 1 + padLen + 8];
        System.arraycopy(data, 7, padded, 0, data.length - 7);
        padded[data.length - 7] = (byte) 0x80;
        long bitLen = ((long) length) * 8L;
        for (int i = 0; i < 8; i++) {
            padded[padded.length - 1 - i] = (byte) ((bitLen >>> (8 * i)) & 0xFF);
        }

        long[] state = sha256Init(java.util.Arrays.copyOfRange(data, 0, 7));
        long[] words = new long[64];
        for (int offset = 0; offset < padded.length; offset += 64) {
            for (int j = 0; j < 16; j++) {
                int p = offset + j * 4;
                words[j] = ((long) (padded[p] & 0xFF) << 24)
                        | ((long) (padded[p + 1] & 0xFF) << 16)
                        | ((long) (padded[p + 2] & 0xFF) << 8)
                        | (long) (padded[p + 3] & 0xFF);
            }
            for (int j = 16; j < 64; j++) words[j] = 0;
            expandSha256Schedule(words, 16);
            long[] working = sha256Rounds(state, words, 0);
            for (int j = 0; j < 8; j++) state[j] = (state[j] + working[j]) & U32;
        }

        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) {
            out[i * 4] = (byte) ((state[i] >>> 24) & 0xFF);
            out[i * 4 + 1] = (byte) ((state[i] >>> 16) & 0xFF);
            out[i * 4 + 2] = (byte) ((state[i] >>> 8) & 0xFF);
            out[i * 4 + 3] = (byte) (state[i] & 0xFF);
        }
        return out;
    }

    private static long[] wordsLe4Even(byte[] data) {
        int paddedLen = data.length + ((4 - (data.length % 4)) % 4);
        int count = paddedLen / 4;
        boolean odd = (count % 2) != 0;
        long[] words = new long[odd ? count + 1 : count];
        byte[] padded = new byte[odd ? paddedLen + 4 : paddedLen];
        System.arraycopy(data, 0, padded, 0, data.length);
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            words[i] = (long) (padded[p] & 0xFF)
                    | ((long) (padded[p + 1] & 0xFF) << 8)
                    | ((long) (padded[p + 2] & 0xFF) << 16)
                    | ((long) (padded[p + 3] & 0xFF) << 24);
        }
        return words;
    }

    private static long[] cs64Digest(byte[] data, byte[] digest) {
        long keyA = (long) (digest[0] & 0xFF)
                | ((long) (digest[1] & 0xFF) << 8)
                | ((long) (digest[2] & 0xFF) << 16)
                | ((long) (digest[3] & 0xFF) << 24);
        long keyB = (long) (digest[4] & 0xFF)
                | ((long) (digest[5] & 0xFF) << 8)
                | ((long) (digest[6] & 0xFF) << 16)
                | ((long) (digest[7] & 0xFF) << 24);
        keyA |= 1L;
        keyB |= 1L;

        long[] factors = {(keyA * CS64_FACTOR) & U32, (keyB * CS64_FACTOR) & U32};

        byte[] prefixed = new byte[data.length + 1];
        prefixed[0] = 0;
        System.arraycopy(data, 0, prefixed, 1, data.length);
        long[] srcWords = wordsLe4Even(prefixed);

        int n = CS64_COEFFICIENTS.length + srcWords.length;
        long[] terms = new long[n];
        long[] offsets = new long[n];

        for (int i = 0; i < CS64_COEFFICIENTS.length; i++) {
            terms[i] = (CS64_COEFFICIENTS[i][0] * factors[i % 2]) & U32;
            offsets[i] = CS64_COEFFICIENTS[i][1];
        }

        for (int i = 0; i < srcWords.length; i++) {
            long word = srcWords[i];
            long term = (word * (i % 2 == 0 ? keyA : keyB)) & U32;
            long offset = (rol16(word) * (i % 2 == 0 ? 0xEF0569FBL : 0xC31713DBL)) & U32;
            if (i == 0) {
                term = (term + ((CS64_ADJUSTMENT0 * factors[0]) & U32)) & U32;
                offset = (offset + CS64_ADJUSTMENT1) & U32;
            }
            terms[CS64_COEFFICIENTS.length + i] = term;
            offsets[CS64_COEFFICIENTS.length + i] = offset;
        }

        long swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int index = 0; index < n; index += 2) {
            long x = terms[index], y = terms[index + 1];
            long t = rol16((offsets[index] + x) & U32);
            long q = (t * 0x76F50F34L) & U32;
            swapAcc = (swapAcc + ((rol16(q) * 0xC3EFEA97L + q) & U32)) & U32;

            t = rol16((offsets[index + 1] + y) & U32);
            q = (t * 0x1881CE3CL) & U32;
            swapLast = (rol16(q) * 0x35BD1EC9L + q) & U32;
            swapAcc = (swapAcc + swapLast) & U32;

            state = (state * keyA + x) & U32;
            state = (rol16(state) * 0xCF98B111L) & U32;
            state = (rol16(state) * 0x87085B9FL) & U32;
            state = (rol16(state) * 0x12CEB96DL) & U32;
            state = (rol16(state) * 0x257E1D83L) & U32;
            acc = (acc + state) & U32;

            t = (state * keyB + y) & U32;
            t = (rol16(t) * 0xA27416F5L) & U32;
            t = (rol16(t) * 0xD38396FFL) & U32;
            state = (rol16((rol16(t) * 0x7C932B89L) & U32) * 0xBFA49F69L) & U32;
            acc = (acc + state) & U32;
        }
        return new long[]{(swapLast ^ state) & U32, (swapAcc ^ acc) & U32};
    }
}
