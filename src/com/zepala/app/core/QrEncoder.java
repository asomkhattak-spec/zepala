package com.zepala.app.core;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1..5).
 * Produces genuinely scannable QR matrices for offline Wi-Fi hotspot credentials
 * (WIFI:T:WPA;S:...;P:...;;) with zero external library dependencies.
 */
public final class QrEncoder {

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= 0x11D;
            }
        }
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];
        }
    }

    // Version 1..5, ECC Level M: {version, dataCodewords, ecCodewordsPerBlock, numBlocks, alignCenter}
    private static final int[][] SPECS_M = {
            {1, 16, 10, 1, -1},
            {2, 28, 16, 1, 18},
            {3, 44, 26, 1, 22},
            {4, 64, 18, 2, 26},
            {5, 86, 24, 2, 30}
    };

    private QrEncoder() {}

    public static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int[] spec = null;
        for (int[] s : SPECS_M) {
            int headerBits = 4 + 8; // byte mode + 8-bit length (for versions 1..9)
            int maxBytes = (s[1] * 8 - headerBits) / 8;
            if (data.length <= maxBytes) {
                spec = s;
                break;
            }
        }
        if (spec == null) {
            // Truncate safely to v5 M capacity (84 bytes) rather than crashing UI
            byte[] cut = new byte[84];
            System.arraycopy(data, 0, cut, 0, 84);
            data = cut;
            spec = SPECS_M[SPECS_M.length - 1];
        }

        int version = spec[0];
        int dataCwCount = spec[1];
        int ecPerBlock = spec[2];
        int numBlocks = spec[3];
        int alignCenter = spec[4];
        int size = 17 + 4 * version;

        // 1. Build bit stream (byte mode 0100 + length + data + terminator + pad bytes)
        byte[] dataCw = buildDataCodewords(data, dataCwCount);

        // 2. Split into RS blocks, compute EC codewords, interleave
        int[] interleaved = interleaveWithEcc(dataCw, numBlocks, ecPerBlock);

        // 3. Draw function patterns
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];
        drawFinder(modules, isFunction, 0, 0);
        drawFinder(modules, isFunction, size - 7, 0);
        drawFinder(modules, isFunction, 0, size - 7);
        drawTiming(modules, isFunction, size);
        if (alignCenter > 0) {
            drawAlignment(modules, isFunction, alignCenter, alignCenter);
        }
        // Dark module
        modules[size - 8][8] = true;
        isFunction[size - 8][8] = true;
        // Reserve format info areas
        reserveFormatInfo(isFunction, size);

        // 4. Place data + ECC bits in zigzag columns
        placeDataBits(modules, isFunction, interleaved, size);

        // 5. Evaluate masks 0..7 and select lowest penalty (ECC Level M = 00)
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] best = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] candidate = copy(modules);
            applyMask(candidate, isFunction, mask, size);
            writeFormatInfo(candidate, 0b00, mask, size);
            int penalty = computePenalty(candidate, size);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                bestMask = mask;
                best = candidate;
            }
        }
        if (best == null) {
            applyMask(modules, isFunction, bestMask, size);
            writeFormatInfo(modules, 0b00, bestMask, size);
            return modules;
        }
        return best;
    }

    private static byte[] buildDataCodewords(byte[] data, int totalDataCw) {
        int totalBits = totalDataCw * 8;
        int[] bits = new int[totalBits];
        int pos = 0;
        // Mode 0100 (Byte)
        pos = appendBits(bits, pos, 0b0100, 4);
        // Count (8 bits for versions 1..9)
        pos = appendBits(bits, pos, data.length, 8);
        for (byte b : data) {
            pos = appendBits(bits, pos, b & 0xFF, 8);
        }
        // Terminator up to 4 zeros
        int term = Math.min(4, totalBits - pos);
        pos += term;
        // Align to byte boundary
        while ((pos % 8) != 0 && pos < totalBits) {
            pos++;
        }
        byte[] out = new byte[totalDataCw];
        for (int i = 0; i < pos / 8; i++) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | bits[i * 8 + b];
            }
            out[i] = (byte) val;
        }
        int padIdx = 0;
        for (int i = pos / 8; i < totalDataCw; i++) {
            out[i] = (byte) ((padIdx++ % 2 == 0) ? 0xEC : 0x11);
        }
        return out;
    }

    private static int appendBits(int[] bits, int pos, int val, int count) {
        for (int i = count - 1; i >= 0 && pos < bits.length; i--) {
            bits[pos++] = (val >>> i) & 1;
        }
        return pos;
    }

    private static int[] interleaveWithEcc(byte[] dataCw, int numBlocks, int ecPerBlock) {
        int blockSize = dataCw.length / numBlocks;
        byte[][] dataBlocks = new byte[numBlocks][blockSize];
        byte[][] ecBlocks = new byte[numBlocks][ecPerBlock];
        int[] gen = rsGeneratorPoly(ecPerBlock);

        for (int b = 0; b < numBlocks; b++) {
            System.arraycopy(dataCw, b * blockSize, dataBlocks[b], 0, blockSize);
            ecBlocks[b] = rsComputeRemainder(dataBlocks[b], gen, ecPerBlock);
        }

        int[] result = new int[dataCw.length + numBlocks * ecPerBlock];
        int idx = 0;
        for (int i = 0; i < blockSize; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[idx++] = dataBlocks[b][i] & 0xFF;
            }
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[idx++] = ecBlocks[b][i] & 0xFF;
            }
        }
        return result;
    }

    private static int[] rsGeneratorPoly(int degree) {
        int[] poly = new int[degree + 1];
        poly[0] = 1;
        for (int i = 0; i < degree; i++) {
            int[] next = new int[degree + 1];
            int factor = EXP[i];
            for (int j = 0; j <= i; j++) {
                next[j] ^= poly[j];
                next[j + 1] ^= gfMul(poly[j], factor);
            }
            poly = next;
        }
        return poly;
    }

    private static byte[] rsComputeRemainder(byte[] data, int[] gen, int ecLen) {
        int[] rem = new int[ecLen];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int j = 0; j < ecLen; j++) {
                rem[j] ^= gfMul(gen[j + 1], factor);
            }
        }
        byte[] out = new byte[ecLen];
        for (int i = 0; i < ecLen; i++) {
            out[i] = (byte) rem[i];
        }
        return out;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return EXP[LOG[a] + LOG[b]];
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int ox, int oy) {
        int size = m.length;
        for (int dy = -1; dy <= 7; dy++) {
            for (int dx = -1; dx <= 7; dx++) {
                int x = ox + dx;
                int y = oy + dy;
                if (x < 0 || y < 0 || x >= size || y >= size) {
                    continue;
                }
                boolean inside = dx >= 0 && dx <= 6 && dy >= 0 && dy <= 6;
                boolean dark = inside && (dx == 0 || dx == 6 || dy == 0 || dy == 6
                        || (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4));
                m[y][x] = dark;
                f[y][x] = true;
            }
        }
    }

    private static void drawTiming(boolean[][] m, boolean[][] f, int size) {
        for (int i = 8; i < size - 8; i++) {
            boolean dark = (i % 2) == 0;
            m[6][i] = dark;
            f[6][i] = true;
            m[i][6] = dark;
            f[i][6] = true;
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean dark = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                m[cy + dy][cx + dx] = dark;
                f[cy + dy][cx + dx] = true;
            }
        }
    }

    private static void reserveFormatInfo(boolean[][] f, int size) {
        for (int i = 0; i <= 8; i++) {
            f[8][i] = true;
            f[i][8] = true;
        }
        for (int i = 0; i < 8; i++) {
            f[8][size - 1 - i] = true;
        }
        for (int i = 0; i < 7; i++) {
            f[size - 1 - i][8] = true;
        }
    }

    private static void placeDataBits(boolean[][] m, boolean[][] f, int[] cw, int size) {
        int bitIdx = 0;
        int totalBits = cw.length * 8;
        int dir = -1;
        for (int col = size - 1; col >= 1; col -= 2) {
            if (col == 6) {
                col--;
            }
            for (int step = 0; step < size; step++) {
                int y = (dir == -1) ? (size - 1 - step) : step;
                for (int c = 0; c < 2; c++) {
                    int x = col - c;
                    if (!f[y][x]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = ((cw[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        m[y][x] = dark;
                    }
                }
            }
            dir = -dir;
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] f, int mask, int size) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (f[y][x]) {
                    continue;
                }
                boolean flip;
                switch (mask) {
                    case 0: flip = ((x + y) % 2) == 0; break;
                    case 1: flip = (y % 2) == 0; break;
                    case 2: flip = (x % 3) == 0; break;
                    case 3: flip = ((x + y) % 3) == 0; break;
                    case 4: flip = (((y / 2) + (x / 3)) % 2) == 0; break;
                    case 5: flip = ((x * y) % 2) + ((x * y) % 3) == 0; break;
                    case 6: flip = ((((x * y) % 2) + ((x * y) % 3)) % 2) == 0; break;
                    default: flip = ((((x + y) % 2) + ((x * y) % 3)) % 2) == 0; break;
                }
                if (flip) {
                    m[y][x] = !m[y][x];
                }
            }
        }
    }

    private static void writeFormatInfo(boolean[][] m, int eccBits, int mask, int size) {
        int data = (eccBits << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) m[8][i] = ((bits >>> i) & 1) != 0;
        m[8][7] = ((bits >>> 6) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[7][8] = ((bits >>> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) m[14 - i][8] = ((bits >>> i) & 1) != 0;

        for (int i = 0; i < 8; i++) m[size - 1 - i][8] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[8][size - 15 + i] = ((bits >>> i) & 1) != 0;
        m[size - 8][8] = true;
    }

    private static int computePenalty(boolean[][] m, int size) {
        int penalty = 0;
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                } else {
                    if (run >= 5) penalty += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) penalty += 3 + (run - 5);
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                } else {
                    if (run >= 5) penalty += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) penalty += 3 + (run - 5);
        }
        return penalty;
    }

    private static boolean[][] copy(boolean[][] src) {
        boolean[][] out = new boolean[src.length][];
        for (int i = 0; i < src.length; i++) {
            out[i] = src[i].clone();
        }
        return out;
    }
}
