/*
 * Ported from Metrolist (GPL-3.0), commit 647341a (meow.nyx.spotlib / spotifyimport).
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import com.revibe.platform.currentTimeMillis

/**
 * Spotify's web-player token endpoint expects a time-based code derived from a
 * fixed secret shipped in the web client. This mirrors that algorithm without
 * javax.crypto so the shared module stays target-neutral.
 */
internal object SpotifyTotp {
    private const val SECRET = ",7/*F(\"rLJ2oxaKL^f+E1xvP@N"
    private const val VERSION = 61
    private const val PERIOD_SECONDS = 30L

    fun version(): Int = VERSION

    fun code(nowEpochMillis: Long = currentTimeMillis()): String {
        val bytes = SECRET.mapIndexed { index, character -> character.code xor (index % 33 + 9) }
        val raw = bytes.joinToString("").encodeToByteArray()
        val key = base32Decode(base32Encode(raw))
        return hotp(key, nowEpochMillis / 1000 / PERIOD_SECONDS)
    }

    private fun hotp(key: ByteArray, counter: Long): String {
        val data = ByteArray(8)
        for (index in 0 until 8) data[7 - index] = ((counter shr (8 * index)) and 0xFF).toByte()
        val digest = hmacSha1(key, data)
        val offset = digest[digest.size - 1].toInt() and 0x0F
        val binary =
            ((digest[offset].toInt() and 0x7F) shl 24) or
                ((digest[offset + 1].toInt() and 0xFF) shl 16) or
                ((digest[offset + 2].toInt() and 0xFF) shl 8) or
                (digest[offset + 3].toInt() and 0xFF)
        return (binary % 1_000_000).toString().padStart(6, '0')
    }

    private fun base32Encode(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val output = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                output.append(alphabet[(buffer shr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        if (bits > 0) output.append(alphabet[(buffer shl (5 - bits)) and 0x1F])
        return output.toString()
    }

    private fun base32Decode(base32: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bits = 0
        val output = ArrayList<Byte>()
        for (character in base32) {
            val value = alphabet.indexOf(character)
            if (value < 0) continue
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                output.add(((buffer shr (bits - 8)) and 0xFF).toByte())
                bits -= 8
            }
        }
        return output.toByteArray()
    }

    private fun hmacSha1(key: ByteArray, data: ByteArray): ByteArray {
        val blockSize = 64
        val normalized = if (key.size > blockSize) sha1(key) else key
        val inner = ByteArray(blockSize) { 0x36 }
        val outer = ByteArray(blockSize) { 0x5c }
        for (index in normalized.indices) {
            inner[index] = (inner[index].toInt() xor normalized[index].toInt()).toByte()
            outer[index] = (outer[index].toInt() xor normalized[index].toInt()).toByte()
        }
        return sha1(outer + sha1(inner + data))
    }

    private fun sha1(message: ByteArray): ByteArray {
        val h = intArrayOf(
            0x67452301,
            0xEFCDAB89.toInt(),
            0x98BADCFE.toInt(),
            0x10325476,
            0xC3D2E1F0.toInt(),
        )
        val bitLength = message.size.toLong() * 8
        val paddedSize = (((message.size + 9) + 63) / 64) * 64
        val padded = ByteArray(paddedSize)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (index in 0 until 8) {
            padded[paddedSize - 1 - index] = ((bitLength shr (8 * index)) and 0xFF).toByte()
        }

        val words = IntArray(80)
        var offset = 0
        while (offset < paddedSize) {
            for (index in 0 until 16) {
                val base = offset + index * 4
                words[index] =
                    ((padded[base].toInt() and 0xFF) shl 24) or
                        ((padded[base + 1].toInt() and 0xFF) shl 16) or
                        ((padded[base + 2].toInt() and 0xFF) shl 8) or
                        (padded[base + 3].toInt() and 0xFF)
            }
            for (index in 16 until 80) {
                words[index] = (words[index - 3] xor words[index - 8] xor words[index - 14] xor words[index - 16])
                    .rotateLeft(1)
            }

            var a = h[0]
            var b = h[1]
            var c = h[2]
            var d = h[3]
            var e = h[4]

            for (index in 0 until 80) {
                val (f, k) = when {
                    index < 20 -> ((b and c) or (b.inv() and d)) to 0x5A827999
                    index < 40 -> (b xor c xor d) to 0x6ED9EBA1
                    index < 60 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt()
                    else -> (b xor c xor d) to 0xCA62C1D6.toInt()
                }
                val temp = a.rotateLeft(5) + f + e + k + words[index]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = temp
            }

            h[0] += a
            h[1] += b
            h[2] += c
            h[3] += d
            h[4] += e
            offset += 64
        }

        val output = ByteArray(20)
        for (index in 0 until 5) {
            output[index * 4] = ((h[index] ushr 24) and 0xFF).toByte()
            output[index * 4 + 1] = ((h[index] ushr 16) and 0xFF).toByte()
            output[index * 4 + 2] = ((h[index] ushr 8) and 0xFF).toByte()
            output[index * 4 + 3] = (h[index] and 0xFF).toByte()
        }
        return output
    }

    private fun Int.rotateLeft(bits: Int): Int = (this shl bits) or (this ushr (32 - bits))
}
