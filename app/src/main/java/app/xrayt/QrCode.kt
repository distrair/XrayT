package app.xrayt

/**
 * Pure-Kotlin ISO/IEC 18004 QR code encoder (byte mode, versions 1..40, EC level M with L fallback).
 */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

object QrCode {
    private const val EC_M = 0 // format bits 00
    private const val EC_L = 1 // format bits 01

    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            EXP[i] = v
            EXP[i + 255] = v
            LOG[v] = i
            v = v shl 1
            if ((v and 0x100) != 0) v = v xor 0x11D
        }
    }

    // Per version 1..40: (count1, total1, data1, [count2, total2, data2])
    private val RS_BLOCKS_M = arrayOf(
        intArrayOf(1, 26, 16), intArrayOf(1, 44, 28), intArrayOf(1, 70, 44), intArrayOf(2, 50, 32),
        intArrayOf(2, 67, 43), intArrayOf(4, 43, 27), intArrayOf(4, 49, 31), intArrayOf(2, 60, 38, 2, 61, 39),
        intArrayOf(3, 58, 36, 2, 59, 37), intArrayOf(4, 69, 43, 1, 70, 44), intArrayOf(1, 80, 50, 4, 81, 51),
        intArrayOf(6, 58, 36, 2, 59, 37), intArrayOf(8, 59, 37, 1, 60, 38), intArrayOf(4, 64, 40, 5, 65, 41),
        intArrayOf(5, 65, 41, 5, 66, 42), intArrayOf(7, 73, 45, 3, 74, 46), intArrayOf(10, 74, 46, 1, 75, 47),
        intArrayOf(9, 69, 43, 4, 70, 44), intArrayOf(3, 70, 44, 11, 71, 45), intArrayOf(3, 67, 41, 13, 68, 42),
        intArrayOf(17, 68, 42), intArrayOf(17, 74, 46), intArrayOf(4, 75, 47, 14, 76, 48), intArrayOf(6, 73, 45, 14, 74, 46),
        intArrayOf(8, 75, 47, 13, 76, 48), intArrayOf(19, 74, 46, 4, 75, 47), intArrayOf(22, 73, 45, 3, 74, 46),
        intArrayOf(3, 73, 45, 23, 74, 46), intArrayOf(21, 73, 45, 7, 74, 46), intArrayOf(19, 75, 47, 10, 76, 48),
        intArrayOf(2, 74, 46, 29, 75, 47), intArrayOf(10, 74, 46, 23, 75, 47), intArrayOf(14, 74, 46, 21, 75, 47),
        intArrayOf(14, 74, 46, 23, 75, 47), intArrayOf(12, 75, 47, 26, 76, 48), intArrayOf(6, 75, 47, 34, 76, 48),
        intArrayOf(29, 74, 46, 14, 75, 47), intArrayOf(13, 74, 46, 32, 75, 47), intArrayOf(40, 75, 47, 7, 76, 48),
        intArrayOf(18, 75, 47, 31, 76, 48)
    )

    private val RS_BLOCKS_L = arrayOf(
        intArrayOf(1, 26, 19), intArrayOf(1, 44, 34), intArrayOf(1, 70, 55), intArrayOf(1, 100, 80),
        intArrayOf(1, 134, 108), intArrayOf(2, 86, 68), intArrayOf(2, 98, 78), intArrayOf(2, 121, 97),
        intArrayOf(2, 146, 116), intArrayOf(2, 86, 68, 2, 87, 69), intArrayOf(4, 101, 81),
        intArrayOf(2, 116, 92, 2, 117, 93), intArrayOf(4, 133, 107), intArrayOf(3, 145, 115, 1, 146, 116),
        intArrayOf(5, 109, 87, 1, 110, 88), intArrayOf(5, 122, 98, 1, 123, 99), intArrayOf(1, 135, 107, 5, 136, 108),
        intArrayOf(5, 150, 120, 1, 151, 121), intArrayOf(3, 141, 113, 4, 142, 114), intArrayOf(3, 135, 107, 5, 136, 108),
        intArrayOf(4, 144, 116, 4, 145, 117), intArrayOf(2, 139, 111, 7, 140, 112), intArrayOf(4, 151, 121, 5, 152, 122),
        intArrayOf(6, 147, 117, 4, 148, 118), intArrayOf(8, 132, 106, 4, 133, 107), intArrayOf(10, 142, 114, 2, 143, 115),
        intArrayOf(8, 152, 122, 4, 153, 123), intArrayOf(3, 147, 117, 10, 148, 118), intArrayOf(7, 146, 116, 7, 147, 117),
        intArrayOf(5, 145, 115, 10, 146, 116), intArrayOf(13, 145, 115, 3, 146, 116), intArrayOf(17, 145, 115),
        intArrayOf(17, 145, 115, 1, 146, 116), intArrayOf(13, 145, 115, 6, 146, 116), intArrayOf(12, 151, 121, 7, 152, 122),
        intArrayOf(6, 151, 121, 14, 152, 122), intArrayOf(17, 152, 122, 4, 153, 123), intArrayOf(4, 152, 122, 18, 153, 123),
        intArrayOf(20, 147, 117, 4, 148, 118), intArrayOf(19, 148, 118, 6, 149, 119)
    )

    private val ALIGN_POSITIONS = arrayOf(
        intArrayOf(),
        intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30), intArrayOf(6, 34),
        intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50),
        intArrayOf(6, 30, 54), intArrayOf(6, 32, 58), intArrayOf(6, 34, 62), intArrayOf(6, 26, 46, 66),
        intArrayOf(6, 26, 48, 70), intArrayOf(6, 26, 50, 74), intArrayOf(6, 30, 54, 78), intArrayOf(6, 30, 56, 82),
        intArrayOf(6, 30, 58, 86), intArrayOf(6, 34, 62, 90), intArrayOf(6, 28, 50, 72, 94), intArrayOf(6, 26, 50, 74, 98),
        intArrayOf(6, 30, 54, 78, 102), intArrayOf(6, 28, 54, 80, 106), intArrayOf(6, 32, 58, 84, 110),
        intArrayOf(6, 30, 58, 86, 114), intArrayOf(6, 34, 62, 90, 118), intArrayOf(6, 26, 50, 74, 98, 122),
        intArrayOf(6, 30, 54, 78, 102, 126), intArrayOf(6, 26, 52, 78, 104, 130), intArrayOf(6, 30, 56, 82, 108, 134),
        intArrayOf(6, 34, 60, 86, 112, 138), intArrayOf(6, 30, 58, 86, 114, 142), intArrayOf(6, 34, 62, 90, 118, 146),
        intArrayOf(6, 30, 54, 78, 102, 126, 150), intArrayOf(6, 24, 50, 76, 102, 128, 154),
        intArrayOf(6, 28, 54, 80, 106, 132, 158), intArrayOf(6, 32, 58, 84, 110, 136, 162),
        intArrayOf(6, 26, 54, 82, 110, 138, 166), intArrayOf(6, 30, 58, 86, 114, 142, 170)
    )

    fun encode(text: String): QrMatrix {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val (version, ecLevel) = selectVersionAndLevel(bytes.size)
        val spec = (if (ecLevel == EC_M) RS_BLOCKS_M else RS_BLOCKS_L)[version - 1]
        val totalDataCodewords = dataCodewordCount(spec)
        val dataCodewords = buildDataCodewords(bytes, version, totalDataCodewords)
        val allCodewords = interleaveAndAddEc(dataCodewords, spec)

        val size = version * 4 + 17
        val modules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        placeFunctionPatterns(size, version, modules, isFunction)
        placeDataBits(size, modules, isFunction, allCodewords)

        val bestMask = chooseBestMask(size, modules, isFunction, ecLevel, version)
        applyMask(size, modules, isFunction, bestMask)
        writeFormatInfo(size, modules, ecLevel, bestMask)
        if (version >= 7) writeVersionInfo(size, modules, version)

        return QrMatrix(size, modules)
    }

    private fun selectVersionAndLevel(byteCount: Int): Pair<Int, Int> {
        for (ecLevel in intArrayOf(EC_M, EC_L)) {
            val table = if (ecLevel == EC_M) RS_BLOCKS_M else RS_BLOCKS_L
            for (v in 1..40) {
                val dataBytes = dataCodewordCount(table[v - 1])
                val headerBits = 4 + if (v < 10) 8 else 16
                val maxPayloadBytes = (dataBytes * 8 - headerBits) / 8
                if (byteCount <= maxPayloadBytes) return v to ecLevel
            }
        }
        error("Data too long for QR code ($byteCount bytes)")
    }

    private fun dataCodewordCount(spec: IntArray): Int {
        var total = spec[0] * spec[2]
        if (spec.size > 3) total += spec[3] * spec[5]
        return total
    }

    private fun buildDataCodewords(bytes: ByteArray, version: Int, totalDataCodewords: Int): ByteArray {
        val bits = BitBuffer()
        bits.append(0b0100, 4) // Byte mode
        bits.append(bytes.size, if (version < 10) 8 else 16)
        for (b in bytes) bits.append(b.toInt() and 0xFF, 8)

        val capacityBits = totalDataCodewords * 8
        bits.append(0, minOf(4, capacityBits - bits.size))
        while (bits.size % 8 != 0) bits.append(0, 1)
        var padByte = 0xEC
        while (bits.size < capacityBits) {
            bits.append(padByte, 8)
            padByte = if (padByte == 0xEC) 0x11 else 0xEC
        }
        return bits.toByteArray()
    }

    private fun interleaveAndAddEc(data: ByteArray, spec: IntArray): ByteArray {
        val dataBlocks = mutableListOf<ByteArray>()
        val ecBlocks = mutableListOf<ByteArray>()
        var offset = 0
        for (g in 0 until spec.size step 3) {
            val count = spec[g]
            val totalLen = spec[g + 1]
            val dataLen = spec[g + 2]
            val ecLen = totalLen - dataLen
            repeat(count) {
                val block = data.copyOfRange(offset, offset + dataLen)
                offset += dataLen
                dataBlocks.add(block)
                ecBlocks.add(rsRemainder(block, ecLen))
            }
        }
        val totalBytes = dataBlocks.sumOf { it.size } + ecBlocks.sumOf { it.size }
        val result = ByteArray(totalBytes)
        var idx = 0
        val maxDataLen = dataBlocks.maxOf { it.size }
        for (i in 0 until maxDataLen) {
            for (b in dataBlocks) if (i < b.size) result[idx++] = b[i]
        }
        val ecLen = ecBlocks[0].size
        for (i in 0 until ecLen) {
            for (b in ecBlocks) result[idx++] = b[i]
        }
        return result
    }

    private fun rsRemainder(data: ByteArray, ecLen: Int): ByteArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecLen) {
            val next = IntArray(gen.size + 1)
            val root = EXP[i]
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
        }
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    private fun placeFunctionPatterns(size: Int, version: Int, modules: BooleanArray, isFunction: BooleanArray) {
        fun setFn(x: Int, y: Int, dark: Boolean) {
            val idx = y * size + x
            modules[idx] = dark
            isFunction[idx] = true
        }

        // Finder patterns + separators
        val corners = arrayOf(0 to 0, size - 7 to 0, 0 to size - 7)
        for ((fx, fy) in corners) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = fx + dx
                    val y = fy + dy
                    if (x in 0 until size && y in 0 until size) {
                        val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                        setFn(x, y, dist != 2 && dist != 4)
                    }
                }
            }
        }

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = i % 2 == 0
            setFn(i, 6, dark)
            setFn(6, i, dark)
        }

        // Dark module
        setFn(8, size - 8, true)

        // Alignment patterns
        val alignPos = ALIGN_POSITIONS[version - 1]
        for (ay in alignPos) {
            for (ax in alignPos) {
                if ((ax <= 8 && ay <= 8) || (ax >= size - 8 && ay <= 8) || (ax <= 8 && ay >= size - 8)) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFn(ax + dx, ay + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info areas
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in 0 until 8) {
            setFn(size - 1 - i, 8, false)
            if (i < 7) setFn(8, size - 1 - i, false)
        }

        // Reserve version info areas
        if (version >= 7) {
            for (i in 0 until 6) {
                for (j in 0 until 3) {
                    setFn(size - 11 + j, i, false)
                    setFn(i, size - 11 + j, false)
                }
            }
        }
    }

    private fun placeDataBits(size: Int, modules: BooleanArray, isFunction: BooleanArray, codewords: ByteArray) {
        var bitIndex = 0
        val totalBits = codewords.size * 8
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val y = if (upward) size - 1 - vert else vert
                for (dx in 0..1) {
                    val x = right - dx
                    val idx = y * size + x
                    if (!isFunction[idx] && bitIndex < totalBits) {
                        val byteVal = codewords[bitIndex ushr 3].toInt() and 0xFF
                        modules[idx] = ((byteVal ushr (7 - (bitIndex and 7))) and 1) != 0
                        bitIndex++
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(size: Int, modules: BooleanArray, isFunction: BooleanArray, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (!isFunction[idx] && maskBit(mask, x, y)) {
                    modules[idx] = !modules[idx]
                }
            }
        }
    }

    private fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
    }

    private fun chooseBestMask(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        ecLevel: Int,
        version: Int
    ): Int {
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val copy = modules.copyOf()
            applyMask(size, copy, isFunction, mask)
            writeFormatInfo(size, copy, ecLevel, mask)
            if (version >= 7) writeVersionInfo(size, copy, version)
            val penalty = penaltyScore(size, copy)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
            }
        }
        return bestMask
    }

    private fun penaltyScore(size: Int, m: BooleanArray): Int {
        var score = 0
        // Rule 1: 5+ consecutive same-color modules in row/col
        for (y in 0 until size) {
            var runColor = m[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = m[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = m[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = m[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        // Rule 2: 2x2 blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = m[y * size + x]
                if (c == m[y * size + x + 1] && c == m[(y + 1) * size + x] && c == m[(y + 1) * size + x + 1]) {
                    score += 3
                }
            }
        }
        // Rule 3: finder-like 1:1:3:1:1 patterns
        fun hasFinderPattern(line: (Int) -> Boolean): Int {
            var count = 0
            for (i in 0..size - 11) {
                val a = line(i) && !line(i + 1) && line(i + 2) && line(i + 3) && line(i + 4) &&
                    !line(i + 5) && line(i + 6) && !line(i + 7) && !line(i + 8) && !line(i + 9) && !line(i + 10)
                val b = !line(i) && !line(i + 1) && !line(i + 2) && !line(i + 3) && line(i + 4) &&
                    !line(i + 5) && line(i + 6) && line(i + 7) && line(i + 8) && !line(i + 9) && line(i + 10)
                if (a || b) count += 40
            }
            return count
        }
        for (y in 0 until size) score += hasFinderPattern { x -> m[y * size + x] }
        for (x in 0 until size) score += hasFinderPattern { y -> m[y * size + x] }
        // Rule 4: dark module balance
        var darkCount = 0
        for (b in m) if (b) darkCount++
        val total = size * size
        val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
        score += k * 10
        return score
    }

    private fun writeFormatInfo(size: Int, modules: BooleanArray, ecLevel: Int, mask: Int) {
        val data = (ecLevel shl 3) or mask
        var rem = data shl 10
        for (i in 4 downTo 0) {
            if ((rem and (1 shl (i + 10))) != 0) rem = rem xor (0x537 shl i)
        }
        val bits = ((data shl 10) or rem) xor 0x5412
        for (i in 0..5) modules[i * size + 8] = ((bits ushr i) and 1) != 0
        modules[7 * size + 8] = ((bits ushr 6) and 1) != 0
        modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
        modules[8 * size + 7] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) modules[8 * size + (14 - i)] = ((bits ushr i) and 1) != 0

        for (i in 0..7) modules[8 * size + (size - 1 - i)] = ((bits ushr i) and 1) != 0
        for (i in 8..14) modules[(size - 15 + i) * size + 8] = ((bits ushr i) and 1) != 0
    }

    private fun writeVersionInfo(size: Int, modules: BooleanArray, version: Int) {
        var rem = version shl 12
        for (i in 5 downTo 0) {
            if ((rem and (1 shl (i + 12))) != 0) rem = rem xor (0x1F25 shl i)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val dark = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            modules[b * size + a] = dark
            modules[a * size + b] = dark
        }
    }

    private class BitBuffer {
        private var buf = ByteArray(64)
        var size = 0
            private set

        fun append(value: Int, length: Int) {
            for (i in length - 1 downTo 0) {
                val byteIdx = size ushr 3
                if (byteIdx >= buf.size) buf = buf.copyOf(buf.size * 2)
                if (((value ushr i) and 1) != 0) {
                    buf[byteIdx] = (buf[byteIdx].toInt() or (1 shl (7 - (size and 7)))).toByte()
                }
                size++
            }
        }

        fun toByteArray(): ByteArray = buf.copyOf((size + 7) ushr 3)
    }
}
