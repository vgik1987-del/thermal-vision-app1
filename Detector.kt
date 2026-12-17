package com.thermalapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import org.tensorflow.lite.Interpreter
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.Channels

/**
 * Детектор на TFLite. Ожидается YOLOv8 в формате .tflite (int8 или float32),
 * вход Nx3xHxW float32 /255, выход [1, 84, N] — координаты боксов + 80 классов COCO.
 * Файл модели положить в app/src/main/assets/yolo.tflite
 * Если файла нет — детектор работает в "пустом" режиме, приложение продолжает показывать видео и GPS.
 */
class Detector(private val context: Context) {

    companion object {
        const val INPUT = 320          // 320 быстрее, 640 точнее — менять под запас FPS
        const val CONF_THR = 0.45f
        const val IOU_THR = 0.45f
        const val N_CLASSES = 80
        private const val CH = 4 + N_CLASSES

        val CLASS_NAMES = arrayOf(
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck",
            "boat", "traffic light", "fire hydrant", "stop sign", "parking meter", "bench",
            "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra",
            "giraffe", "backpack", "umbrella", "handbag", "tie", "suitcase", "frisbee",
            "skis", "snowboard", "sports ball", "kite", "baseball bat", "baseball glove",
            "skateboard", "surfboard", "tennis racket", "bottle", "wine glass", "cup",
            "fork", "knife", "spoon", "bowl", "banana", "apple", "sandwich", "orange",
            "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair", "couch",
            "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse",
            "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink",
            "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier",
            "toothbrush"
        )
    }

    private var interpreter: Interpreter? = null
    private var inputBytes = 0

    init {
        try {
            val model = loadModel("yolo.tflite")
            interpreter = Interpreter(model, Interpreter.Options().apply { setNumThreads(4) })
            // Определяем размер входа из самой модели
            val inShape = interpreter!!.getInputTensor(0).shape() // [1, 3, H, W]
            val h = inShape[2]
            inputBytes = h
        } catch (e: Exception) {
            interpreter = null
        }
    }

    private fun loadModel(name: String): java.nio.MappedByteBuffer {
        context.assets.openFd(name).use { fd ->
            Channels.newInputStream(fd.createInputStream()).let { ins ->
                val channel = ins.channel ?: throw IllegalStateException()
                return channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, channel.size())
            }
        }
    }

    val ready: Boolean get() = interpreter != null

    fun detectNv21(nv21: ByteArray, srcW: Int, srcH: Int): List<Detection> {
        val interp = interpreter ?: return emptyList()
        val bmp = nv21ToBitmap(nv21, srcW, srcH) ?: return emptyList()
        val side = inputBytes
        val scaled = Bitmap.createScaledBitmap(bmp, side, side, true)

        val input = ByteBuffer.allocateDirect(4 * side * side * 3).order(ByteOrder.nativeOrder())
        val px = IntArray(side * side)
        scaled.getPixels(px, 0, side, 0, 0, side, side)
        for (p in px) {
            input.putFloat(((p shr 16) and 0xFF) / 255f)
            input.putFloat(((p shr 8) and 0xFF) / 255f)
            input.putFloat((p and 0xFF) / 255f)
        }
        input.rewind()

        val outShape = interp.getOutputTensor(0).shape() // ждём [1, 84, N]
        val ch = outShape[1]
        val n = outShape[2]
        val out = Array(1) { Array(ch) { FloatArray(n) } }
        interp.run(input, out)
        return postprocess(out[0], ch, n, srcW, srcH)
    }

    private fun postprocess(raw: Array<FloatArray>, ch: Int, n: Int, srcW: Int, srcH: Int): List<Detection> {
        val sx = srcW.toFloat() / INPUT
        val sy = srcH.toFloat() / INPUT
        val candidates = ArrayList<Detection>(32)
        for (i in 0 until n) {
            var best = -1f
            var bestId = -1
            for (c in 4 until ch) {
                val s = raw[c][i]
                if (s > best) { best = s; bestId = c - 4 }
            }
            if (best < CONF_THR || bestId < 0) continue
            val cx = raw[0][i]; val cy = raw[1][i]
            val w = raw[2][i]; val h = raw[3][i]
            candidates.add(
                Detection(
                    (cx - w / 2f) * sx, (cy - h / 2f) * sy,
                    (cx + w / 2f) * sx, (cy + h / 2f) * sy,
                    CLASS_NAMES[bestId], best
                )
            )
        }
        return nms(candidates)
    }

    /** Простой NMS: жадное подавление пересекающихся боксов */
    private fun nms(boxes: List<Detection>): List<Detection> {
        val sorted = boxes.sortedByDescending { it.conf }.toMutableList()
        val keep = ArrayList<Detection>()
        while (sorted.isNotEmpty()) {
            val cur = sorted.removeAt(0)
            keep.add(cur)
            sorted.removeAll { b ->
                val iou = iou(cur, b)
                iou > IOU_THR
            }
        }
        return keep
    }

    private fun iou(a: Detection, b: Detection): Float {
        val ix1 = maxOf(a.x1, b.x1); val iy1 = maxOf(a.y1, b.y1)
        val ix2 = minOf(a.x2, b.x2); val iy2 = minOf(a.y2, b.y2)
        val iw = (ix2 - ix1).coerceAtLeast(0f); val ih = (iy2 - iy1).coerceAtLeast(0f)
        val inter = iw * ih
        val areaA = (a.x2 - a.x1) * (a.y2 - a.y1)
        val areaB = (b.x2 - b.x1) * (b.y2 - b.y1)
        val union = areaA + areaB - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun nv21ToBitmap(nv21: ByteArray, w: Int, h: Int): Bitmap? {
        return try {
            val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, w, h), 90, out)
            val bytes = out.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }
    }

    fun close() {
        interpreter?.close()
        interpreter = null
    }
}
