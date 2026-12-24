package com.musehelm.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Low-latency native 16kHz / 16-bit / Mono PCM capture bypassing WebView HTTPS restrictions.
 * Streams 40ms frames directly over WebSocket binary frames while emitting smooth RMS levels.
 */
class VoiceRecorderEngine(private val scope: CoroutineScope) {
    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    private var recordJob: Job? = null
    @Volatile
    private var active = false

    @SuppressLint("MissingPermission")
    fun start(onChunk: (ByteArray, Int) -> Unit): Boolean {
        if (active) return true
        val sampleRate = 16000
        val channelCfg = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelCfg, encoding)
        if (minBuf <= 0) return false

        val chunkBytes = 1280 // 40ms @ 16kHz 16-bit mono
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            channelCfg,
            encoding,
            maxOf(minBuf * 2, chunkBytes * 4),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        active = true
        recorder.startRecording()
        recordJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(chunkBytes)
            var smoothed = 0f
            try {
                while (active && isActive) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        onChunk(buf, read)
                        val rms = computeNormalizedRms(buf, read)
                        smoothed = smoothed * 0.45f + rms * 0.55f
                        _amplitude.value = smoothed
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                _amplitude.value = 0f
            }
        }
        return true
    }

    fun stop() {
        active = false
        recordJob?.cancel()
        recordJob = null
        _amplitude.value = 0f
    }

    private fun computeNormalizedRms(pcm: ByteArray, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        val bb = ByteBuffer.wrap(pcm, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val s = bb.short.toDouble() / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / sampleCount)
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }
}
