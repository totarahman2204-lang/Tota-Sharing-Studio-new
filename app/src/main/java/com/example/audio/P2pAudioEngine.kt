package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

class P2pAudioEngine(private val appContext: Context? = null) {

  private val micRunning = AtomicBoolean(false)
  private val speakerRunning = AtomicBoolean(false)

  private var audioRecord: AudioRecord? = null
  private var aec: AcousticEchoCanceler? = null
  private var ns: NoiseSuppressor? = null
  private var agc: AutomaticGainControl? = null
  private var micThread: Thread? = null

  private var audioTrack: AudioTrack? = null
  private var speakerThread: Thread? = null
  // Tight 6-frame (~60ms max) playout queue to prevent latency buildup
  private val speakerQueue = ArrayBlockingQueue<ByteArray>(6)

  @Volatile var micGain: Float = 1.0f
  @Volatile var speakerGain: Float = 0.9f
  @Volatile private var recordingSink: ((ByteArray) -> Unit)? = null
  @Volatile private var onMicLevel: ((Float) -> Unit)? = null
  @Volatile private var onIncomingLevel: ((Float) -> Unit)? = null

  // High-pass & noise gate filter state (reset when mic restarts)
  private var hpfPrevIn = 0f
  private var hpfPrevOut = 0f
  private var gateEnvelope = 1f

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
    val bufferBytes = maxOf(minBuf, FRAME_BYTES * 2)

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
      if (AutomaticGainControl.isAvailable()) {
        agc = AutomaticGainControl.create(record.audioSessionId)?.apply { enabled = true }
      }
    } catch (_: Exception) {
    }

    hpfPrevIn = 0f
    hpfPrevOut = 0f
    gateEnvelope = 1f
    audioRecord = record
    micRunning.set(true)
    updateAudioManagerMode()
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
                val (processed, rms) = processCleanMicFrame(frame, micGain)
                onMicLevel?.invoke(rms)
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
      agc?.release()
    } catch (_: Exception) {
    }
    try {
      audioRecord?.release()
    } catch (_: Exception) {
    }
    aec = null
    ns = null
    agc = null
    audioRecord = null
    updateAudioManagerMode()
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
    val bufferBytes = maxOf(minBuf, FRAME_BYTES * 2)

    val usage =
      if (micRunning.get()) AudioAttributes.USAGE_VOICE_COMMUNICATION
      else AudioAttributes.USAGE_MEDIA

    val builder =
      AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(usage)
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
    updateAudioManagerMode()
    track.play()

    speakerThread =
      Thread(
          {
            while (speakerRunning.get()) {
              try {
                val frame = speakerQueue.take()
                if (!speakerRunning.get()) break
                // Anti-storing feedback guard: when mic & speaker both active locally, duck speaker headroom
                val effectiveGain =
                  if (micRunning.get()) (speakerGain * ANTI_STORING_SPEAKER_DUCK).coerceAtMost(0.75f)
                  else speakerGain
                val cleanOut = applySoftLimiterGain(frame, effectiveGain)
                track.write(cleanOut, 0, cleanOut.size)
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
    updateAudioManagerMode()
    onIncomingLevel?.invoke(0f)
  }

  fun feedStudioAudioFrame(pcmFrame: ByteArray, fromLocalMic: Boolean) {
    recordingSink?.invoke(pcmFrame)
    if (!fromLocalMic) {
      onIncomingLevel?.invoke(measureRms(pcmFrame))
      if (speakerRunning.get()) {
        // Never allow > 2 frames (~20ms) backlog to accumulate in jitter queue
        while (speakerQueue.size >= 2) {
          speakerQueue.poll()
        }
        speakerQueue.offer(pcmFrame)
      }
    }
  }

  private fun updateAudioManagerMode() {
    val ctx = appContext ?: return
    try {
      val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
      val desired =
        if (micRunning.get()) AudioManager.MODE_IN_COMMUNICATION else AudioManager.MODE_NORMAL
      if (am.mode != desired) {
        am.mode = desired
      }
    } catch (_: Exception) {
    }
  }

  /**
   * Real-time zero-noise / anti-storing PCM DSP:
   * 1) 1st-order ~95Hz High-Pass Filter removes rumble, hum, and wind thump
   * 2) Smooth adaptive noise gate suppresses hiss below -46 dBFS without choppy cuts
   * 3) Soft-knee anti-clipping limiter prevents harsh digital clipping & feedback howling (storing)
   */
  fun processCleanMicFrame(
    pcm: ByteArray,
    gain: Float,
  ): Pair<ByteArray, Float> {
    val out = ByteArray(pcm.size)
    val sampleCount = pcm.size / 2
    if (sampleCount == 0) return out to 0f

    val floats = FloatArray(sampleCount)
    var sumSqRaw = 0.0
    var idx = 0
    for (s in 0 until sampleCount) {
      val lo = pcm[idx].toInt() and 0xFF
      val hi = pcm[idx + 1].toInt()
      val raw = ((hi shl 8) or lo).toShort().toFloat() / 32768f

      // 1) High-pass filter (~95Hz @ 48kHz)
      val hp = HPF_ALPHA * (hpfPrevOut + raw - hpfPrevIn)
      hpfPrevIn = raw
      hpfPrevOut = hp

      floats[s] = hp
      sumSqRaw += hp * hp
      idx += 2
    }

    // 2) Smooth noise gate with fast attack / gentle release
    val frameRms = sqrt(sumSqRaw / sampleCount).toFloat()
    val targetGate = if (frameRms < NOISE_GATE_THRESHOLD) NOISE_GATE_FLOOR else 1.0f
    val coef = if (targetGate > gateEnvelope) 0.55f else 0.14f
    gateEnvelope += (targetGate - gateEnvelope) * coef

    var sumSqOut = 0.0
    idx = 0
    for (s in 0 until sampleCount) {
      val gated = floats[s] * gateEnvelope * gain
      // 3) Soft-knee limiter above 0.78f -> smooth ceiling at ~0.95f
      val limited = softLimitSample(gated)
      sumSqOut += limited * limited
      val pcmInt = (limited * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
      out[idx] = (pcmInt and 0xFF).toByte()
      out[idx + 1] = ((pcmInt ushr 8) and 0xFF).toByte()
      idx += 2
    }

    val outRms = (sqrt(sumSqOut / sampleCount) * 2.2).toFloat().coerceIn(0f, 1f)
    return out to outRms
  }

  private fun applySoftLimiterGain(pcm: ByteArray, gain: Float): ByteArray {
    val out = ByteArray(pcm.size)
    var i = 0
    while (i + 1 < out.size) {
      val lo = pcm[i].toInt() and 0xFF
      val hi = pcm[i + 1].toInt()
      val sample = ((hi shl 8) or lo).toShort().toFloat() / 32768f
      val limited = softLimitSample(sample * gain)
      val scaled = (limited * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
      out[i] = (scaled and 0xFF).toByte()
      out[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
      i += 2
    }
    return out
  }

  private fun softLimitSample(x: Float): Float {
    val ax = abs(x)
    if (ax <= SOFT_LIMIT_KNEE) return x
    val excess = ax - SOFT_LIMIT_KNEE
    val headroom = SOFT_LIMIT_CEILING - SOFT_LIMIT_KNEE
    val compressed = SOFT_LIMIT_KNEE + headroom * (excess / (headroom + excess))
    return if (x < 0f) -compressed else compressed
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
    const val FRAME_DURATION_MS = 10
    const val FRAME_BYTES = (SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8) * FRAME_DURATION_MS) / 1000 // 960 bytes

    private const val HPF_ALPHA = 0.9876f
    private const val NOISE_GATE_THRESHOLD = 0.0052f
    private const val NOISE_GATE_FLOOR = 0.03f
    private const val SOFT_LIMIT_KNEE = 0.78f
    private const val SOFT_LIMIT_CEILING = 0.95f
    private const val ANTI_STORING_SPEAKER_DUCK = 0.62f
  }
}
