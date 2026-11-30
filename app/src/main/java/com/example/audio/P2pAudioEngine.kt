package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class P2pAudioEngine {

  private val micRunning = AtomicBoolean(false)
  private val speakerRunning = AtomicBoolean(false)

  private var audioRecord: AudioRecord? = null
  private var aec: AcousticEchoCanceler? = null
  private var ns: NoiseSuppressor? = null
  private var micThread: Thread? = null

  private var audioTrack: AudioTrack? = null
  private var speakerThread: Thread? = null
  private val speakerQueue = ArrayBlockingQueue<ByteArray>(24)

  @Volatile var micGain: Float = 1.2f
  @Volatile var speakerGain: Float = 1.0f
  @Volatile private var recordingSink: ((ByteArray) -> Unit)? = null
  @Volatile private var onMicLevel: ((Float) -> Unit)? = null
  @Volatile private var onIncomingLevel: ((Float) -> Unit)? = null

  fun setLevelCallbacks(onMic: (Float) -> Unit, onIncoming: (Float) -> Unit) {
    onMicLevel = onMic
    onIncomingLevel = onIncoming
  }

  fun setRecordingSink(sink: ((ByteArray) -> Unit)?) {
    recordingSink = sink
  }

  @SuppressLint("MissingPermission")
  fun startLocalMic(onPcmFrame: (ByteArray) -> Unit): Boolean {
    if (micRunning.get()) return true
    val minBuf =
      AudioRecord.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    if (minBuf <= 0) return false
    val bufferBytes = maxOf(minBuf, FRAME_BYTES * 4)

    val source = MediaRecorder.AudioSource.VOICE_COMMUNICATION
    val record =
      try {
        AudioRecord(
          source,
          SAMPLE_RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          bufferBytes,
        )
      } catch (_: Exception) {
        AudioRecord(
          MediaRecorder.AudioSource.MIC,
          SAMPLE_RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          bufferBytes,
        )
      }

    if (record.state != AudioRecord.STATE_INITIALIZED) {
      record.release()
      return false
    }

    try {
      if (AcousticEchoCanceler.isAvailable()) {
        aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
      }
      if (NoiseSuppressor.isAvailable()) {
        ns = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
      }
    } catch (_: Exception) {
    }

    audioRecord = record
    micRunning.set(true)
    record.startRecording()

    micThread =
      Thread(
          {
            val frame = ByteArray(FRAME_BYTES)
            while (micRunning.get()) {
              var offset = 0
              while (offset < frame.size && micRunning.get()) {
                val read = record.read(frame, offset, frame.size - offset)
                if (read <= 0) break
                offset += read
              }
              if (offset == frame.size && micRunning.get()) {
                val processed = applyGainAndMeasure(frame, micGain) { rms -> onMicLevel?.invoke(rms) }
                onPcmFrame(processed)
              }
            }
          },
          "TotaP2pMicCapture",
        )
        .apply {
          priority = Thread.MAX_PRIORITY
          start()
        }
    return true
  }

  fun stopLocalMic() {
    micRunning.set(false)
    try {
      audioRecord?.stop()
    } catch (_: Exception) {
    }
    try {
      aec?.release()
    } catch (_: Exception) {
    }
    try {
      ns?.release()
    } catch (_: Exception) {
    }
    try {
      audioRecord?.release()
    } catch (_: Exception) {
    }
    aec = null
    ns = null
    audioRecord = null
    onMicLevel?.invoke(0f)
  }

  fun startSpeakerOutput() {
    if (speakerRunning.get()) return
    val minBuf =
      AudioTrack.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    val bufferBytes = maxOf(minBuf, FRAME_BYTES * 4)

    val builder =
      AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        )
        .setBufferSizeInBytes(bufferBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
    }

    val track = builder.build()
    if (track.state != AudioTrack.STATE_INITIALIZED) {
      track.release()
      return
    }

    audioTrack = track
    speakerQueue.clear()
    speakerRunning.set(true)
    track.play()

    speakerThread =
      Thread(
          {
            while (speakerRunning.get()) {
              try {
                val frame = speakerQueue.take()
                if (!speakerRunning.get()) break
                val boosted =
                  if (speakerGain != 1.0f) {
                    applyGainOnly(frame, speakerGain)
                  } else {
                    frame
                  }
                track.write(boosted, 0, boosted.size)
              } catch (_: InterruptedException) {
                break
              } catch (_: Exception) {
              }
            }
          },
          "TotaP2pSpeakerPlay",
        )
        .apply {
          priority = Thread.MAX_PRIORITY
          start()
        }
  }

  fun stopSpeakerOutput() {
    speakerRunning.set(false)
    speakerQueue.clear()
    speakerThread?.interrupt()
    speakerThread = null
    try {
      audioTrack?.pause()
      audioTrack?.flush()
      audioTrack?.stop()
      audioTrack?.release()
    } catch (_: Exception) {
    }
    audioTrack = null
    onIncomingLevel?.invoke(0f)
  }

  fun feedStudioAudioFrame(pcmFrame: ByteArray, fromLocalMic: Boolean) {
    recordingSink?.invoke(pcmFrame)
    if (!fromLocalMic) {
      onIncomingLevel?.invoke(measureRms(pcmFrame))
      if (speakerRunning.get()) {
        if (!speakerQueue.offer(pcmFrame)) {
          speakerQueue.poll()
          speakerQueue.offer(pcmFrame)
        }
      }
    }
  }

  private fun applyGainAndMeasure(
    pcm: ByteArray,
    gain: Float,
    rmsCallback: (Float) -> Unit,
  ): ByteArray {
    val out = pcm.copyOf()
    var sumSq = 0.0
    val sampleCount = out.size / 2
    var i = 0
    while (i + 1 < out.size) {
      val lo = out[i].toInt() and 0xFF
      val hi = out[i + 1].toInt()
      val rawSample = ((hi shl 8) or lo).toShort().toInt()
      val scaled = (rawSample * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
      out[i] = (scaled and 0xFF).toByte()
      out[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
      val norm = scaled / 32768.0
      sumSq += norm * norm
      i += 2
    }
    val rms = if (sampleCount > 0) sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f) else 0f
    rmsCallback(rms)
    return out
  }

  private fun applyGainOnly(pcm: ByteArray, gain: Float): ByteArray {
    val out = pcm.copyOf()
    var i = 0
    while (i + 1 < out.size) {
      val lo = out[i].toInt() and 0xFF
      val hi = out[i + 1].toInt()
      val rawSample = ((hi shl 8) or lo).toShort().toInt()
      val scaled = (rawSample * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
      out[i] = (scaled and 0xFF).toByte()
      out[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
      i += 2
    }
    return out
  }

  private fun measureRms(pcm: ByteArray): Float {
    var sumSq = 0.0
    val count = pcm.size / 2
    var i = 0
    while (i + 1 < pcm.size) {
      val lo = pcm[i].toInt() and 0xFF
      val hi = pcm[i + 1].toInt()
      val sample = ((hi shl 8) or lo).toShort().toInt() / 32768.0
      sumSq += sample * sample
      i += 2
    }
    return if (count > 0) (sqrt(sumSq / count) * 2.2).toFloat().coerceIn(0f, 1f) else 0f
  }

  fun release() {
    stopLocalMic()
    stopSpeakerOutput()
    recordingSink = null
  }

  companion object {
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val FRAME_DURATION_MS = 20
    const val FRAME_BYTES = (SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8) * FRAME_DURATION_MS) / 1000 // 1920 bytes
  }
}
