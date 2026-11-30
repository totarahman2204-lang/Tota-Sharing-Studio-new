package com.example.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RemoteAudioVideoMuxer(
  private val context: Context,
  private val audioEngine: P2pAudioEngine,
) {

  private val recordingAudio = AtomicBoolean(false)
  private val pcmQueue = ArrayBlockingQueue<ByteArray>(64)
  private var encoderThread: Thread? = null
  private var tempAudioFile: File? = null

  fun startAudioTrackCapture(cacheDir: File): File {
    stopAudioTrackCapture()
    val outFile = File(cacheDir, "tota_p2p_audio_${System.currentTimeMillis()}.mp4")
    tempAudioFile = outFile
    pcmQueue.clear()
    recordingAudio.set(true)

    audioEngine.setRecordingSink { pcm ->
      if (recordingAudio.get()) {
        if (!pcmQueue.offer(pcm)) {
          pcmQueue.poll()
          pcmQueue.offer(pcm)
        }
      }
    }

    encoderThread =
      Thread({ encodePcmLoop(outFile) }, "TotaAacEncoder").apply { start() }
    return outFile
  }

  fun stopAudioTrackCapture(): File? {
    recordingAudio.set(false)
    audioEngine.setRecordingSink(null)
    try {
      encoderThread?.join(2500)
    } catch (_: InterruptedException) {
    }
    encoderThread = null
    return tempAudioFile
  }

  fun muxAndSaveToGallery(videoFile: File, audioFile: File?): Pair<Uri, String>? {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val finalName = "TotaStudio_$timestamp.mp4"
    val tempMerged = File(context.cacheDir, finalName)

    try {
      val videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
      val videoTrackIdx = findTrack(videoExtractor, "video/")
      if (videoTrackIdx < 0) {
        videoExtractor.release()
        return null
      }
      videoExtractor.selectTrack(videoTrackIdx)
      val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)

      val audioExtractor =
        if (audioFile != null && audioFile.exists() && audioFile.length() > 256L) {
          MediaExtractor().apply { setDataSource(audioFile.absolutePath) }
        } else null
      val audioTrackIdx = audioExtractor?.let { findTrack(it, "audio/") } ?: -1
      val audioFormat = if (audioTrackIdx >= 0) audioExtractor?.getTrackFormat(audioTrackIdx) else null
      if (audioExtractor != null && audioTrackIdx >= 0) {
        audioExtractor.selectTrack(audioTrackIdx)
      }

      val muxer = MediaMuxer(tempMerged.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      val outVideoTrack = muxer.addTrack(videoFormat)
      val outAudioTrack = if (audioFormat != null) muxer.addTrack(audioFormat) else -1
      muxer.start()

      val buffer = ByteBuffer.allocate(1024 * 1024)
      val info = MediaCodec.BufferInfo()

      // Copy video samples
      while (true) {
        val sampleSize = videoExtractor.readSampleData(buffer, 0)
        if (sampleSize < 0) break
        info.offset = 0
        info.size = sampleSize
        info.presentationTimeUs = videoExtractor.sampleTime
        info.flags =
          if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            MediaCodec.BUFFER_FLAG_KEY_FRAME
          } else 0
        muxer.writeSampleData(outVideoTrack, buffer, info)
        videoExtractor.advance()
      }

      // Copy remote P2P audio samples
      if (audioExtractor != null && outAudioTrack >= 0) {
        while (true) {
          val sampleSize = audioExtractor.readSampleData(buffer, 0)
          if (sampleSize < 0) break
          info.offset = 0
          info.size = sampleSize
          info.presentationTimeUs = audioExtractor.sampleTime
          info.flags = 0
          muxer.writeSampleData(outAudioTrack, buffer, info)
          audioExtractor.advance()
        }
      }

      muxer.stop()
      muxer.release()
      videoExtractor.release()
      audioExtractor?.release()

      return persistMp4ToMovies(tempMerged, finalName)
    } catch (_: Exception) {
      return null
    } finally {
      videoFile.delete()
      audioFile?.delete()
      tempMerged.delete()
    }
  }

  private fun persistMp4ToMovies(sourceMp4: File, displayName: String): Pair<Uri, String>? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
          put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
          put(
            MediaStore.Video.Media.RELATIVE_PATH,
            "${Environment.DIRECTORY_MOVIES}/Tota Sharing Studio",
          )
          put(MediaStore.Video.Media.IS_PENDING, 1)
        }
      val resolver = context.contentResolver
      val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
      resolver.openOutputStream(uri, "w")?.use { out ->
        sourceMp4.inputStream().use { input -> input.copyTo(out, 256 * 1024) }
      }
      val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
      resolver.update(uri, done, null, null)
      return uri to displayName
    }

    val moviesDir =
      File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Tota Sharing Studio").apply {
        mkdirs()
      }
    val dest = File(moviesDir, displayName)
    sourceMp4.copyTo(dest, overwrite = true)
    val uri =
      try {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
      } catch (_: Exception) {
        Uri.fromFile(dest)
      }
    return uri to displayName
  }

  private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int {
    for (i in 0 until extractor.trackCount) {
      val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
      if (mime.startsWith(mimePrefix)) return i
    }
    return -1
  }

  private fun encodePcmLoop(outputFile: File) {
    val sampleRate = P2pAudioEngine.SAMPLE_RATE
    val format =
      MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, P2pAudioEngine.FRAME_BYTES * 2)
      }

    var codec: MediaCodec? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    var audioTrackIndex = -1

    try {
      codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
      codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      codec.start()
      muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

      val bufferInfo = MediaCodec.BufferInfo()
      val silenceFrame = ByteArray(P2pAudioEngine.FRAME_BYTES)
      var totalSamples = 0L

      while (recordingAudio.get()) {
        val frame = pcmQueue.poll(P2pAudioEngine.FRAME_DURATION_MS.toLong(), TimeUnit.MILLISECONDS)
          ?: silenceFrame
        val inIdx = codec.dequeueInputBuffer(10_000)
        if (inIdx >= 0) {
          val inBuf = codec.getInputBuffer(inIdx)
          inBuf?.clear()
          inBuf?.put(frame, 0, minOf(frame.size, inBuf.remaining()))
          val ptsUs = (totalSamples * 1_000_000L) / sampleRate
          codec.queueInputBuffer(inIdx, 0, frame.size, ptsUs, 0)
          totalSamples += frame.size / 2
        }

        while (true) {
          val outIdx = codec.dequeueOutputBuffer(bufferInfo, 0)
          if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            if (!muxerStarted) {
              audioTrackIndex = muxer.addTrack(codec.outputFormat)
              muxer.start()
              muxerStarted = true
            }
          } else if (outIdx >= 0) {
            val encoded = codec.getOutputBuffer(outIdx)
            if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
              encoded.position(bufferInfo.offset)
              encoded.limit(bufferInfo.offset + bufferInfo.size)
              muxer.writeSampleData(audioTrackIndex, encoded, bufferInfo)
            }
            codec.releaseOutputBuffer(outIdx, false)
          } else {
            break
          }
        }
      }

      // Send EOS
      val eosIdx = codec.dequeueInputBuffer(10_000)
      if (eosIdx >= 0) {
        val ptsUs = (totalSamples * 1_000_000L) / sampleRate
        codec.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
      }
      var drainRetries = 0
      while (drainRetries < 30) {
        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          if (!muxerStarted) {
            audioTrackIndex = muxer.addTrack(codec.outputFormat)
            muxer.start()
            muxerStarted = true
          }
        } else if (outIdx >= 0) {
          val encoded = codec.getOutputBuffer(outIdx)
          if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
            encoded.position(bufferInfo.offset)
            encoded.limit(bufferInfo.offset + bufferInfo.size)
            muxer.writeSampleData(audioTrackIndex, encoded, bufferInfo)
          }
          codec.releaseOutputBuffer(outIdx, false)
          if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
          drainRetries++
        }
      }
    } catch (_: Exception) {
    } finally {
      try {
        codec?.stop()
        codec?.release()
      } catch (_: Exception) {
      }
      try {
        if (muxerStarted) muxer?.stop()
        muxer?.release()
      } catch (_: Exception) {
      }
    }
  }
}
