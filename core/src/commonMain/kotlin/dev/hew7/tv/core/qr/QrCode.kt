package dev.hew7.tv.core.qr

/**
 * A QR code for a short text (the phone sign-in address), so no library is needed. Byte mode,
 * error correction level M, versions 1–10 (up to 213 bytes), one fixed mask. Follows the QR code
 * specification (ISO/IEC 18004); the structure mirrors Project Nayuki's reference encoder.
 */
class QrCode private constructor(val size: Int, private val modules: BooleanArray) {

    /** True for a dark module at column [x], row [y]. */
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    companion object {
        private const val MAX_VERSION = 10
        private const val MASK = 0
        // Level M: format bits 00; codewords per block and number of blocks, for versions 1–10.
        private val ECC_PER_BLOCK = intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
        private val BLOCKS = intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)

        /** Encodes [text] as UTF-8 in the smallest version that holds it. */
        fun encode(text: String): QrCode {
            val data = text.encodeToByteArray()
            for (version in 1..MAX_VERSION) {
                val capacityBits = dataCodewords(version) * 8
                if (4 + 8 + data.size * 8 <= capacityBits) return build(version, data, capacityBits)
            }
            throw IllegalArgumentException("Text too long for a QR code here")
        }

        private fun build(version: Int, data: ByteArray, capacityBits: Int): QrCode {
            // Mode (byte), length (8 bits up to version 9, 16 after), the bytes, then the end and padding.
            val bits = ArrayList<Boolean>(capacityBits)
            fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits += (value ushr i) and 1 != 0 }
            put(0b0100, 4)
            put(data.size, if (version <= 9) 8 else 16)
            data.forEach { put(it.toInt() and 0xFF, 8) }
            put(0, minOf(4, capacityBits - bits.size))
            put(0, (8 - bits.size % 8) % 8)
            var pad = 0xEC
            while (bits.size < capacityBits) { put(pad, 8); pad = pad xor (0xEC xor 0x11) }
            val codewords = ByteArray(bits.size / 8) { i -> (0 until 8).fold(0) { acc, j -> (acc shl 1) or (if (bits[i * 8 + j]) 1 else 0) }.toByte() }

            val size = version * 4 + 17
            val grid = Grid(size)
            grid.drawFunctionPatterns(version)
            grid.drawCodewords(withErrorCorrection(version, codewords))
            grid.applyMask()
            grid.drawFormatBits()
            return QrCode(size, grid.modules)
        }

        private fun rawDataModules(version: Int): Int {
            var result = (16 * version + 128) * version + 64
            if (version >= 2) {
                val align = version / 7 + 2
                result -= (25 * align - 10) * align - 55
                if (version >= 7) result -= 36
            }
            return result
        }

        private fun dataCodewords(version: Int) = rawDataModules(version) / 8 - ECC_PER_BLOCK[version] * BLOCKS[version]

        private fun withErrorCorrection(version: Int, data: ByteArray): ByteArray {
            val blocks = BLOCKS[version]
            val eccLen = ECC_PER_BLOCK[version]
            val raw = rawDataModules(version) / 8
            val shortBlocks = blocks - raw % blocks
            val shortLen = raw / blocks
            val divisor = reedSolomonDivisor(eccLen)
            val all = ArrayList<ByteArray>()
            var k = 0
            for (i in 0 until blocks) {
                val dat = data.copyOfRange(k, k + shortLen - eccLen + if (i < shortBlocks) 0 else 1)
                k += dat.size
                val block = dat.copyOf(shortLen + 1)
                reedSolomonRemainder(dat, divisor).copyInto(block, block.size - eccLen)
                all += block
            }
            val out = ByteArray(raw)
            var n = 0
            for (i in 0 until shortLen + 1) for (j in all.indices) {
                // Short blocks have no byte at the position long blocks use for their extra data byte.
                if (i != shortLen - eccLen || j >= shortBlocks) out[n++] = all[j][i]
            }
            return out
        }

        private fun reedSolomonDivisor(degree: Int): ByteArray {
            val result = ByteArray(degree)
            result[degree - 1] = 1
            var root = 1
            for (i in 0 until degree) {
                for (j in result.indices) {
                    result[j] = gfMul(result[j].toInt() and 0xFF, root).toByte()
                    if (j + 1 < result.size) result[j] = (result[j].toInt() xor result[j + 1].toInt()).toByte()
                }
                root = gfMul(root, 0x02)
            }
            return result
        }

        private fun reedSolomonRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
            val result = ByteArray(divisor.size)
            for (b in data) {
                val factor = (b.toInt() xor result[0].toInt()) and 0xFF
                result.copyInto(result, 0, 1)
                result[result.size - 1] = 0
                for (i in result.indices) result[i] = (result[i].toInt() xor gfMul(divisor[i].toInt() and 0xFF, factor)).toByte()
            }
            return result
        }

        private fun gfMul(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((y ushr i) and 1) * x)
            }
            return z
        }

        private fun alignmentPositions(version: Int, size: Int): IntArray {
            if (version == 1) return IntArray(0)
            val count = version / 7 + 2
            val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
            val result = IntArray(count)
            result[0] = 6
            var pos = size - 7
            for (i in count - 1 downTo 1) { result[i] = pos; pos -= step }
            return result
        }
    }

    private class Grid(val size: Int) {
        val modules = BooleanArray(size * size)
        private val function = BooleanArray(size * size)

        fun set(x: Int, y: Int, dark: Boolean) {
            modules[y * size + x] = dark
            function[y * size + x] = true
        }

        fun drawFunctionPatterns(version: Int) {
            for (i in 0 until size) {
                set(6, i, i % 2 == 0)
                set(i, 6, i % 2 == 0)
            }
            finder(3, 3)
            finder(size - 4, 3)
            finder(3, size - 4)
            val align = alignmentPositions(version, size)
            for (i in align.indices) for (j in align.indices) {
                val corner = (i == 0 && j == 0) || (i == 0 && j == align.size - 1) || (i == align.size - 1 && j == 0)
                if (!corner) alignment(align[i], align[j])
            }
            drawFormatBits()
            if (version >= 7) {
                var rem = version
                repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
                val bits = (version shl 12) or rem
                for (i in 0 until 18) {
                    val dark = (bits ushr i) and 1 != 0
                    val a = size - 11 + i % 3
                    val b = i / 3
                    set(a, b, dark)
                    set(b, a, dark)
                }
            }
        }

        private fun finder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                set(x, y, d != 2 && d != 4)
            }
        }

        private fun alignment(cx: Int, cy: Int) {
            for (dy in -2..2) for (dx in -2..2) set(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }

        /** Level M (bits 00) and the mask, with their BCH check bits, in both places; plus the dark module. */
        fun drawFormatBits() {
            val data = (0 shl 3) or MASK
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = (bits ushr i) and 1 != 0
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6))
            set(8, 8, bit(7))
            set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(size - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true)
        }

        fun drawCodewords(data: ByteArray) {
            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!function[y * size + x] && i < data.size * 8) {
                        modules[y * size + x] = ((data[i ushr 3].toInt() ushr (7 - (i and 7))) and 1) != 0
                        i++
                    }
                }
                right -= 2
            }
        }

        /** Mask 0: flip every module where (x + y) is even, outside the function patterns. */
        fun applyMask() {
            for (y in 0 until size) for (x in 0 until size) {
                if (!function[y * size + x] && (x + y) % 2 == 0) modules[y * size + x] = !modules[y * size + x]
            }
        }
    }
}
