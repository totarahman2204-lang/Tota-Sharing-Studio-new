package com.example.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PhoneCameraStreamer(private val appContext: Context) {

  private val active = AtomicBoolean(false)
  private var analysisExecutor: ExecutorService? = null
  private var lastSentMs = 0L

  fun bindAndStream(
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView?,
    useFrontCamera: Boolean,
    onJpegFrame: (ByteArray) -> Unit,
    onError: (String) -> Unit = {},
  ) {
    active.set(true)
    if (analysisExecutor == null || analysisExecutor?.isShutdown == true) {
      analysisExecutor = Executors.newSingleThreadExecutor()
    }
    val executor = analysisExecutor!!

    val providerFuture = ProcessCameraProvider.getInstance(appContext)
    providerFuture.addListener(
      {
        try {
          if (!active.get()) return@addListener
          val provider = providerFuture.get()
          val resSelector =
            ResolutionSelector.Builder()
              .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
              .setResolutionStrategy(
                ResolutionStrategy(
                  Size(960, 540),
                  ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                )
              )
              .build()

          val preview =
            previewView?.let { pv ->
              Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
            }

          val analysis =
            ImageAnalysis.Builder()
              .setResolutionSelector(resSelector)
              .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
              .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
              .build()

          analysis.setAnalyzer(executor) { image ->
            try {
              val now = System.currentTimeMillis()
              if (active.get() && now - lastSentMs >= MIN_FRAME_INTERVAL_MS) {
                lastSentMs = now
                encodeImageProxyToJpeg(image)?.let(onJpegFrame)
              }
            } catch (_: Exception) {
            } finally {
              image.close()
            }
          }

          val selector =
            if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
            else CameraSelector.DEFAULT_BACK_CAMERA

          provider.unbindAll()
          if (preview != null) {
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
          } else {
            provider.bindToLifecycle(lifecycleOwner, selector, analysis)
          }
        } catch (e: Exception) {
          onError(e.message ?: "Kamera gagal dimulai")
        }
      },
      ContextCompat.getMainExecutor(appContext),
    )
  }

  fun stop() {
    active.set(false)
    try {
      val provider = ProcessCameraProvider.getInstance(appContext).get()
      ContextCompat.getMainExecutor(appContext).execute {
        try {
          provider.unbindAll()
        } catch (_: Exception) {
        }
      }
    } catch (_: Exception) {
    }
    analysisExecutor?.shutdownNow()
    analysisExecutor = null
  }

  private fun encodeImageProxyToJpeg(image: ImageProxy): ByteArray? {
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val rawNv21 = yuv420888ToNv21(image)
    val rotation = image.imageInfo.rotationDegrees
    val (nv21, outW, outH) =
      when (rotation) {
        90 -> rotateNv21Clockwise90(rawNv21, width, height) to height toTriple width
        180 -> rotateNv21_180(rawNv21, width, height) to width toTriple height
        270 -> rotateNv21CounterClockwise90(rawNv21, width, height) to height toTriple width
        else -> rawNv21 to width toTriple height
      }
    val yuv = YuvImage(nv21, ImageFormat.NV21, outW, outH, null)
    val baos = ByteArrayOutputStream(48 * 1024)
    yuv.compressToJpeg(Rect(0, 0, outW, outH), JPEG_QUALITY, baos)
    return baos.toByteArray()
  }

  private infix fun <A, B, C> Pair<A, B>.toTriple(c: C): Triple<A, B, C> = Triple(first, second, c)

  private fun yuv420888ToNv21(image: ImageProxy): ByteArray {
    val w = image.width
    val h = image.height
    val ySize = w * h
    val uvSize = ySize / 2
    val nv21 = ByteArray(ySize + uvSize)

    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]

    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer

    val yRowStride = yPlane.rowStride
    val yPixelStride = yPlane.pixelStride
    var pos = 0
    if (yPixelStride == 1 && yRowStride == w) {
      yBuf.get(nv21, 0, ySize)
      pos = ySize
    } else {
      val rowBuf = ByteArray(yRowStride)
      for (row in 0 until h) {
        yBuf.position(row * yRowStride)
        val toRead = minOf(yRowStride, yBuf.remaining())
        yBuf.get(rowBuf, 0, toRead)
        for (col in 0 until w) {
          nv21[pos++] = rowBuf[col * yPixelStride]
        }
      }
    }

    val chromaH = h / 2
    val chromaW = w / 2
    val uRowStride = uPlane.rowStride
    val uPixelStride = uPlane.pixelStride
    val vRowStride = vPlane.rowStride
    val vPixelStride = vPlane.pixelStride

    val uRow = ByteArray(uRowStride)
    val vRow = ByteArray(vRowStride)

    for (row in 0 until chromaH) {
      vBuf.position(row * vRowStride)
      val vRead = minOf(vRowStride, vBuf.remaining())
      vBuf.get(vRow, 0, vRead)

      uBuf.position(row * uRowStride)
      val uRead = minOf(uRowStride, uBuf.remaining())
      uBuf.get(uRow, 0, uRead)

      for (col in 0 until chromaW) {
        val vIdx = col * vPixelStride
        val uIdx = col * uPixelStride
        nv21[pos++] = if (vIdx < vRead) vRow[vIdx] else 128.toByte()
        nv21[pos++] = if (uIdx < uRead) uRow[uIdx] else 128.toByte()
      }
    }
    return nv21
  }

  private fun rotateNv21Clockwise90(src: ByteArray, w: Int, h: Int): ByteArray {
    val out = ByteArray(src.size)
    val ySize = w * h
    var idx = 0
    for (x in 0 until w) {
      for (y in h - 1 downTo 0) {
        out[idx++] = src[y * w + x]
      }
    }
    for (x in 0 until w step 2) {
      for (y in (h / 2) - 1 downTo 0) {
        val srcIdx = ySize + y * w + x
        out[idx++] = src[srcIdx]
        out[idx++] = src[srcIdx + 1]
      }
    }
    return out
  }

  private fun rotateNv21CounterClockwise90(src: ByteArray, w: Int, h: Int): ByteArray {
    val out = ByteArray(src.size)
    val ySize = w * h
    var idx = 0
    for (x in w - 1 downTo 0) {
      for (y in 0 until h) {
        out[idx++] = src[y * w + x]
      }
    }
    for (x in w - 2 downTo 0 step 2) {
      for (y in 0 until h / 2) {
        val srcIdx = ySize + y * w + x
        out[idx++] = src[srcIdx]
        out[idx++] = src[srcIdx + 1]
      }
    }
    return out
  }

  private fun rotateNv21_180(src: ByteArray, w: Int, h: Int): ByteArray {
    val out = ByteArray(src.size)
    val ySize = w * h
    var idx = 0
    for (i in ySize - 1 downTo 0) {
      out[idx++] = src[i]
    }
    var i = src.size - 2
    while (i >= ySize) {
      out[idx++] = src[i]
      out[idx++] = src[i + 1]
      i -= 2
    }
    return out
  }

  companion object {
    private const val MIN_FRAME_INTERVAL_MS = 42L // ~24 fps smooth low-latency video
    private const val JPEG_QUALITY = 74
  }
}
