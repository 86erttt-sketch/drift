package com.example.shutoku

import android.content.res.AssetManager
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Загруженный в RAM PCM-аудиоклип (нормализованный float [-1f..+1f], 0 аллокаций при воспроизведении).
 */
class PcmSample(
    val left: FloatArray,
    val right: FloatArray,
    val sampleRate: Int,
    val isStereo: Boolean
) {
    val frameCount: Int get() = left.size
}

/**
 * Компактный загрузчик 16-битных WAV-сэмплов из assets/audio/ с безопасным откатом при отсутствии файла.
 */
class SoundAssetBank {
    var bovFlutter: PcmSample? = null
        private set
    var supraBov: PcmSample? = null
        private set
    var exhaustPop: PcmSample? = null
        private set
    var supraExhaustPop: PcmSample? = null
        private set
    var gearShift: PcmSample? = null
        private set
    var supraGearShift: PcmSample? = null
        private set
    var challengerPop: PcmSample? = null
        private set
    var challengerGearShift: PcmSample? = null
        private set
    var handbrakePull: PcmSample? = null
        private set
    var barrierImpact: PcmSample? = null
        private set
    var cityAmbience: PcmSample? = null
        private set
    var tireDriftLoop: PcmSample? = null
        private set
    var tireScrubLoop: PcmSample? = null
        private set

    @Volatile
    var loaded: Boolean = false
        private set

    fun loadAll(assets: AssetManager) {
        if (loaded) return
        bovFlutter = loadWavOptional(assets, "rb26_bov_flutter.wav")
        supraBov = loadWavOptional(assets, "supra_2jz_bov.wav")
        exhaustPop = loadWavOptional(assets, "exhaust_pop.wav")
        supraExhaustPop = loadWavOptional(assets, "supra_2jz_pop.wav")
        gearShift = loadWavOptional(assets, "gear_shift.wav")
        supraGearShift = loadWavOptional(assets, "supra_gear_shift.wav")
        challengerPop = loadWavOptional(assets, "challenger_v8_pop.wav")
        challengerGearShift = loadWavOptional(assets, "challenger_shift.wav")
        handbrakePull = loadWavOptional(assets, "handbrake_pull.wav")
        barrierImpact = loadWavOptional(assets, "barrier_impact.wav")
        cityAmbience = loadWavOptional(assets, "city_night_ambience.wav")
        tireDriftLoop = loadWavOptional(assets, "tire_drift_loop.wav")
        tireScrubLoop = loadWavOptional(assets, "tire_scrub_loop.wav")
        loaded = true
    }

    private fun loadWavOptional(assets: AssetManager, fileName: String): PcmSample? {
        val candidates = arrayOf("audio/$fileName", fileName)
        for (path in candidates) {
            try {
                val raw = assets.open(path).use { it.readBytes() }
                val parsed = parseWavPcm16(raw)
                if (parsed != null) return parsed
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun parseWavPcm16(raw: ByteArray): PcmSample? {
        if (raw.size < 44) return null
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        if (raw[0] != 'R'.code.toByte() || raw[1] != 'I'.code.toByte() ||
            raw[2] != 'F'.code.toByte() || raw[3] != 'F'.code.toByte()
        ) return null
        if (raw[8] != 'W'.code.toByte() || raw[9] != 'A'.code.toByte() ||
            raw[10] != 'V'.code.toByte() || raw[11] != 'E'.code.toByte()
        ) return null

        var audioFormat = 1
        var channels = 1
        var sampleRate = 44100
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        var off = 12
        while (off + 8 <= raw.size) {
            val id0 = raw[off].toInt().toChar()
            val id1 = raw[off + 1].toInt().toChar()
            val id2 = raw[off + 2].toInt().toChar()
            val id3 = raw[off + 3].toInt().toChar()
            val chunkSize = bb.getInt(off + 4)
            val bodyStart = off + 8
            if (chunkSize < 0 || bodyStart + chunkSize > raw.size) break

            if (id0 == 'f' && id1 == 'm' && id2 == 't' && id3 == ' ' && chunkSize >= 16) {
                audioFormat = bb.getShort(bodyStart).toInt() and 0xFFFF
                channels = bb.getShort(bodyStart + 2).toInt() and 0xFFFF
                sampleRate = bb.getInt(bodyStart + 4)
                bitsPerSample = bb.getShort(bodyStart + 14).toInt() and 0xFFFF
            } else if (id0 == 'd' && id1 == 'a' && id2 == 't' && id3 == 'a') {
                dataOffset = bodyStart
                dataSize = chunkSize
                break
            }
            off = bodyStart + chunkSize + (chunkSize and 1)
        }

        if (audioFormat != 1 || bitsPerSample != 16 || dataOffset < 0 || dataSize <= 0) return null
        if (channels != 1 && channels != 2) return null

        val bytesPerFrame = channels * 2
        val frameCount = dataSize / bytesPerFrame
        if (frameCount <= 0) return null

        val left = FloatArray(frameCount)
        val right = if (channels == 2) FloatArray(frameCount) else left
        val invScale = 1f / 32768f

        var p = dataOffset
        if (channels == 1) {
            for (i in 0 until frameCount) {
                left[i] = bb.getShort(p).toFloat() * invScale
                p += 2
            }
        } else {
            for (i in 0 until frameCount) {
                left[i] = bb.getShort(p).toFloat() * invScale
                right[i] = bb.getShort(p + 2).toFloat() * invScale
                p += 4
            }
        }
        return PcmSample(left, right, sampleRate, channels == 2)
    }
}
