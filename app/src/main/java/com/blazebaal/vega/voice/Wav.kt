package com.blazebaal.vega.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    /** PCM 16 bit mono → file WAV in memoria. */
    fun encode(pcm: ShortArray, sampleRate: Int): ByteArray {
        val dataSize = pcm.size * 2
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        buffer.put("data".toByteArray()).putInt(dataSize)
        for (s in pcm) buffer.putShort(s)
        return buffer.array()
    }

    /** Porta il volume a un livello pieno (senza distorcere), così anche la voce bassa si capisce bene. */
    fun normalize(pcm: ShortArray): ShortArray {
        var peak = 1
        for (s in pcm) {
            val a = kotlin.math.abs(s.toInt())
            if (a > peak) peak = a
        }
        val gain = (29_000.0 / peak).coerceIn(1.0, 12.0)
        if (gain <= 1.05) return pcm
        return ShortArray(pcm.size) { i -> (pcm[i] * gain).toInt().coerceIn(-32_768, 32_767).toShort() }
    }

    /** Se i byte sono un WAV restituisce (offset dei dati, sample rate), altrimenti null. */
    fun header(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 24_000
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = bb.getInt(pos + 4)
            if (id == "fmt ") rate = bb.getInt(pos + 12)
            if (id == "data") return (pos + 8) to rate
            pos += 8 + size
        }
        return null
    }
}
