package app.xrayt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {
    @Test
    fun encodeMatchesReferenceMatrixForUrl() {
        val matrix = QrCode.encode("https://example.com/sub")
        assertEquals(25, matrix.size)

        val actual = buildString(matrix.size * matrix.size) {
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    append(if (matrix[x, y]) '1' else '0')
                }
            }
        }
        val expected =
            "1111111001011100101111111100000100001111110100000110111010111000100010111011011101010001111001011101101110101110110010101110110000010101000110010000011111111010101010101111111000000001101001010000000010111110011101000011111001111100100001100010100010011100101000011110010101111101101011110111011000011111011011101111011010111101000001110001010010101010100110000111010011110111000010100110011111110001101111100011011011111010000000000110010111000110001111111001100010101010111100000101100101010001101010111010100011111111101111011101011000001011011111101110101011110100000110110000010001100001101110011111111010011000011111111"
        assertEquals(expected, actual)
    }

    @Test
    fun encodeSupportsLongUrisRequiringVersionInfo() {
        val longUri = "vless://00000000-0000-0000-0000-000000000000@example.com:443?encryption=none&security=reality&sni=example.com&fp=chrome&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=12345678&type=tcp&headerType=none#" +
            "a".repeat(220)
        val matrix = QrCode.encode(longUri)
        assertTrue(matrix.size >= 45) // Version 7+ is >= 45x45
        // Dark module at (8, size - 8)
        assertTrue(matrix[8, matrix.size - 8])
    }
}
