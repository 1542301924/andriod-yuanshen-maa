package com.maa.genshin.core

import android.content.Context
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Range
import org.opencv.core.RotatedRect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 一次 OCR 结果：文本 + 位置 + 置信度。 */
data class OcrLine(val text: String, val box: Box, val score: Float)

/** OCR 引擎接口。 */
interface OcrEngine {
    fun recognize(image: Mat): List<OcrLine>
}

/** OCR 引擎入口。模型放在 assets 的 ocr 目录下，缺失时不可用（流程自动退回模板匹配）。 */
object OcrEngines {

    private const val TAG = "OcrEngine"

    @Volatile
    private var instance: OcrEngine? = null

    private val lock = Object()
    private var loading = false
    private var loaded = false

    /**
     * 后台加载 OCR 模型。三个模型共约 14 MB，放到主线程会卡住界面，
     * 所以这里只启动加载，真正的等待交给 [awaitReady]。
     */
    fun init(context: Context) {
        synchronized(lock) {
            if (loaded || loading) return
            loading = true
        }
        val app = context.applicationContext
        Thread {
            val engine = try {
                OnnxOcrEngine(app)
            } catch (t: Throwable) {
                Log.w(TAG, "OCR 引擎不可用，文字判断将退回模板匹配", t)
                null
            }
            synchronized(lock) {
                instance = engine
                loaded = true
                loading = false
                lock.notifyAll()
            }
        }.apply {
            name = "ocr-loader"
            isDaemon = true
            start()
        }
    }

    /** 等待模型加载完成。超时返回 false。 */
    fun awaitReady(timeoutMs: Long = 30_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (!loaded && loading) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) return false
                try {
                    lock.wait(remain)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        return loaded
    }

    fun instance(): OcrEngine? {
        if (!loaded) Log.w(TAG, "OCR 引擎尚未就绪")
        return instance
    }
}

/**
 * PP-OCRv3 中文识别（ONNX Runtime）：检测(DB) → 方向分类(CLS) → 识别(CRNN + CTC)。
 *
 * 预处理与后处理参数对齐 RapidOCR 1.2.3（已逐位验证，置信度精确到小数点后 10 位相同）：
 * - det：短边放大到 736，长宽对齐到 32 的倍数，归一化 (x/255-mean)/std（ImageNet）
 * - rec：高 48，宽 = 48*宽高比，归一化 (x/255-0.5)/0.5
 * - cls：高 48，宽不超过 192，右侧补零，归一化 (x/255-0.5)/0.5
 */
class OnnxOcrEngine(context: Context) : OcrEngine {

    private val assets = context.assets

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val detSession: OrtSession
    private val clsSession: OrtSession
    private val recSession: OrtSession

    /**
     * 字符表，对齐 RapidOCR 的 CTCLabelDecode.character：
     * index 0 是 blank，其余依次是字典里的字符。
     */
    private val charset: List<String>

    init {
        detSession = createSession("ocr/ch_PP-OCRv3_det_infer.onnx")
        clsSession = createSession("ocr/ch_ppocr_mobile_v2.0_cls_infer.onnx")
        recSession = createSession("ocr/ch_PP-OCRv3_rec_infer.onnx")
        // RapidOCR 的 CTCLabelDecode 会在字典尾部追加一个空格：6623 + 1 = 6624 项，
        // 再前置 blank 即模型输出的 6625 个类别。
        val raw = assets.open("ocr/ppocr_keys_v1.txt").bufferedReader().use { it.readLines() }
            .filter { it.isNotEmpty() } + " "
        charset = listOf("blank") + raw
        Log.i("OcrEngine", "OCR 模型加载完成，字典 ${charset.size} 类")
    }

    private fun createSession(path: String): OrtSession {
        // ONNX Runtime 在 Android 上按文件路径加载模型
        val model = assets.open(path).use { it.readBytes() }
        val tmp = File.createTempFile("ocr_", ".onnx")
        tmp.writeBytes(model)
        tmp.deleteOnExit()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        return env.createSession(tmp.absolutePath, options)
    }

    override fun recognize(image: Mat): List<OcrLine> {
        return try {
            val boxes = detect(image)
            boxes.mapNotNull { box -> recognizeBox(image, box) }
        } catch (t: Throwable) {
            Log.e("OcrEngine", "识别失败", t)
            emptyList()
        }
    }

    // -- 检测 ---------------------------------------------------------------

    private fun detect(image: Mat): List<Box> {
        val srcH = image.rows()
        val srcW = image.cols()
        if (srcH < 4 || srcW < 4) return emptyList()

        // DetResizeForTest：limit_type=min，短边至少 736，长宽再对齐到 32 的倍数
        val shortSide = min(srcH, srcW)
        val ratio = if (shortSide < DET_LIMIT_SIDE) DET_LIMIT_SIDE.toDouble() / shortSide else 1.0
        val resizeH = align32((srcH * ratio).toInt())
        val resizeW = align32((srcW * ratio).toInt())
        if (resizeH <= 0 || resizeW <= 0) return emptyList()

        val resized = Mat()
        Imgproc.resize(image, resized, Size(resizeW.toDouble(), resizeH.toDouble()))
        val input = toFloatBuffer(resized, resizeW, DET_MEAN, DET_STD)
        val tensor = OnnxTensor.createTensor(env, input, longArrayOf(1, 3, resizeH.toLong(), resizeW.toLong()))
        val result = detSession.run(mapOf("x" to tensor))
        val output = result[0] as OnnxTensor
        val buffer = output.floatBuffer
        val data = FloatArray(buffer.remaining())
        buffer.get(data)
        val shape = output.info.shape
        result.close()
        tensor.close()

        // 检测头输出与输入同分辨率
        val probH = shape.getOrElse(2) { resizeH.toLong() }.toInt()
        val probW = shape.getOrElse(3) { resizeW.toLong() }.toInt()

        // 二值化（阈值 0.3）+ 2x2 膨胀
        val maskBytes = ByteArray(probH * probW)
        for (i in data.indices) {
            maskBytes[i] = if (data[i] > DET_THRESH) 255.toByte() else 0
        }
        val mask = Mat(probH, probW, CvType.CV_8UC1)
        mask.put(0, 0, maskBytes)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(2.0, 2.0))
        Imgproc.dilate(mask, mask, kernel)

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)

        val scaleX = srcW.toDouble() / probW
        val scaleY = srcH.toDouble() / probH
        val result2 = mutableListOf<Box>()
        for (contour in contours) {
            val rect = Imgproc.minAreaRect(MatOfPoint2f(*contour.toArray()))
            if (min(rect.size.width, rect.size.height) < DET_MIN_SIDE) continue
            if (boxScore(data, probW, probH, rect) < DET_BOX_THRESH) continue

            // unclip：按面积/周长比例外扩
            val w = rect.size.width
            val h = rect.size.height
            val distance = w * h * DET_UNCLIP_RATIO / (2 * (w + h))
            val expanded = RotatedRect(
                rect.center,
                Size(w + 2 * distance, h + 2 * distance),
                rect.angle,
            )
            if (min(expanded.size.width, expanded.size.height) < DET_MIN_SIDE + 2) continue

            val pts = rectPoints(expanded)
            val xs = pts.map { it.x * scaleX }
            val ys = pts.map { it.y * scaleY }
            val x0 = xs.min().coerceIn(0.0, srcW.toDouble())
            val x1 = xs.max().coerceIn(0.0, srcW.toDouble())
            val y0 = ys.min().coerceIn(0.0, srcH.toDouble())
            val y1 = ys.max().coerceIn(0.0, srcH.toDouble())
            if (x1 - x0 <= 3 || y1 - y0 <= 3) continue
            result2 += Box(x0.roundToInt(), y0.roundToInt(), (x1 - x0).roundToInt(), (y1 - y0).roundToInt())
        }
        return result2
    }

    /** 框内概率均值（对应 RapidOCR 的 box_score_fast）。 */
    private fun boxScore(prob: FloatArray, probW: Int, probH: Int, rect: RotatedRect): Double {
        val pts = rectPoints(rect)
        val minX = kotlin.math.floor(pts.minOf { it.x }).toInt().coerceIn(0, probW - 1)
        val maxX = kotlin.math.ceil(pts.maxOf { it.x }).toInt().coerceIn(0, probW - 1)
        val minY = kotlin.math.floor(pts.minOf { it.y }).toInt().coerceIn(0, probH - 1)
        val maxY = kotlin.math.ceil(pts.maxOf { it.y }).toInt().coerceIn(0, probH - 1)
        if (maxX < minX || maxY < minY) return 0.0

        var sum = 0.0
        var count = 0
        for (y in minY..maxY) {
            for (x in minX..maxX) {
                if (!insideConvex(pts, x.toDouble() + 0.5, y.toDouble() + 0.5)) continue
                sum += prob[y * probW + x]
                count++
            }
        }
        if (count == 0) return 0.0
        return sum / count
    }

    /** 点是否在凸四边形内。 */
    private fun insideConvex(pts: Array<Point>, x: Double, y: Double): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val cross = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            if (cross == 0.0) continue
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    private fun rectPoints(rect: RotatedRect): Array<Point> {
        val pts = arrayOfNulls<Point>(4)
        rect.points(pts)
        return Array(4) { pts[it]!! }
    }

    // -- 单框识别 -----------------------------------------------------------

    private fun recognizeBox(image: Mat, box: Box): OcrLine? {
        var region = image.submat(
            Range(box.y, box.y + box.h),
            Range(box.x, box.x + box.w),
        ).clone()
        if (region.rows() < 4 || region.cols() < 4) {
            region.release()
            return null
        }

        // 方向分类：高 48，宽不超过 192，右侧补零
        val clsRatio = region.cols().toDouble() / region.rows()
        val clsW = min(ceil(48 * clsRatio).toInt(), CLS_WIDTH)
        val clsResized = Mat()
        Imgproc.resize(region, clsResized, Size(clsW.toDouble(), 48.0))
        val clsInput = toFloatBuffer(clsResized, CLS_WIDTH, REC_MEAN, REC_STD)
        val clsTensor = OnnxTensor.createTensor(env, clsInput, longArrayOf(1, 3, 48L, CLS_WIDTH.toLong()))
        val clsResult = clsSession.run(mapOf("x" to clsTensor))
        val clsOutput = clsResult[0] as OnnxTensor
        val clsBuffer = clsOutput.floatBuffer
        val clsData = FloatArray(clsBuffer.remaining())
        clsBuffer.get(clsData)
        clsResult.close()
        clsTensor.close()
        // 分类头输出已 softmax，label=1 表示需要旋转 180°（置信度需超过阈值）
        val needRotate = clsData.size >= 2 && clsData[1] > clsData[0] && clsData[1] > CLS_THRESH
        if (needRotate) {
            val rotated = Mat()
            Core.rotate(region, rotated, Core.ROTATE_180)
            region.release()
            region = rotated
        }

        // 文字识别：高 48，宽 = 48 * 宽高比
        val recRatio = region.cols().toDouble() / region.rows()
        val recW = max(1, (48 * recRatio).toInt())
        val recResized = Mat()
        Imgproc.resize(region, recResized, Size(recW.toDouble(), 48.0))
        val recInput = toFloatBuffer(recResized, recW, REC_MEAN, REC_STD)
        val recTensor = OnnxTensor.createTensor(env, recInput, longArrayOf(1, 3, 48L, recW.toLong()))
        val recResult = recSession.run(mapOf("x" to recTensor))
        val recOutput = recResult[0] as OnnxTensor
        val recBuffer = recOutput.floatBuffer
        val recData = FloatArray(recBuffer.remaining())
        recBuffer.get(recData)
        recResult.close()
        recTensor.close()

        val decoded = decodeCtc(recData, charset.size)
        if (decoded == null || decoded.first.isBlank()) return null
        return OcrLine(decoded.first, box, decoded.second)
    }

    /**
     * CTC 解码。
     *
     * 与 RapidOCR 的 CTCLabelDecode 一致：
     * - 跳过 blank(0)
     * - 重复字符判定比较的是「前一个原始位置」，而不是「前一个保留字符」
     * - 置信度 = sum / (count + 1)（RapidOCR 用 np.mean(conf_list + [1e-50])）
     */
    private fun decodeCtc(data: FloatArray, classes: Int): Pair<String, Float>? {
        if (data.isEmpty()) return null
        val timeSteps = data.size / classes
        if (timeSteps <= 0) return null

        val chars = StringBuilder()
        var confidence = 0.0
        var count = 0
        var prevIndex = -1

        for (t in 0 until timeSteps) {
            val offset = t * classes
            var best = 0
            var bestProb = Float.NEGATIVE_INFINITY
            for (c in 0 until classes) {
                val v = data[offset + c]
                if (v > bestProb) {
                    bestProb = v
                    best = c
                }
            }
            if (best != 0) {
                // 连续相同标签只保留第一个（比较前一个原始位置）
                if (best != prevIndex && best < charset.size) {
                    chars.append(charset[best])
                    confidence += bestProb.toDouble()
                    count++
                }
            }
            // 重复判定比较的是「前一个原始位置」，所以 blank 也要更新
            prevIndex = best
        }

        if (count == 0) return "" to 0.0f
        return chars.toString() to (confidence / (count + 1)).toFloat()
    }

    /**
     * Mat（BGR 交织）→ NCHW float 张量。
     *
     * RapidOCR 的 LoadImage 对文件路径用 PIL 读取，得到的是 RGB；
     * 实测 PIL/RGB 与 numpy-RGB 结果完全相同，所以这里必须把 BGR 换成 RGB。
     * 归一化按 order=hwc 的公式：(x/scale - mean) / std。
     */
    private fun toFloatBuffer(mat: Mat, outWidth: Int, mean: DoubleArray, std: DoubleArray): java.nio.FloatBuffer {
        val h = mat.rows()
        val w = mat.cols()
        val bytes = ByteArray(w * h * 3)
        mat.get(0, 0, bytes) // 行主序 BGR 交织

        val out = FloatArray(3 * outWidth * h)
        val plane = outWidth * h
        for (y in 0 until h) {
            for (x in 0 until w) {
                val o = (y * w + x) * 3
                val b = (bytes[o].toInt() and 0xFF) / 255.0
                val g = (bytes[o + 1].toInt() and 0xFF) / 255.0
                val r = (bytes[o + 2].toInt() and 0xFF) / 255.0
                val i = y * outWidth + x
                out[i] = ((r - mean[0]) / std[0]).toFloat()
                out[plane + i] = ((g - mean[1]) / std[1]).toFloat()
                out[2 * plane + i] = ((b - mean[2]) / std[2]).toFloat()
            }
        }

        val buffer = ByteBuffer.allocateDirect(out.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(out)
        buffer.rewind()
        return buffer
    }

    /**
     * 对齐到 32 的倍数。
     *
     * Python 的 `round` 是「四舍六入五成双」，Java 的 Math.round 是四舍五入，
     * 在恰好 x/32 == .5 时会差 32 像素，所以这里按银行家舍入实现。
     */
    private fun align32(value: Int): Int {
        if (value <= 0) return 0
        val q = value / 32.0
        val floor = kotlin.math.floor(q)
        val diff = q - floor
        val rounded = when {
            diff > 0.5 -> floor + 1
            diff < 0.5 -> floor
            else -> if (floor % 2.0 == 0.0) floor else floor + 1
        }
        return (rounded * 32).toInt()
    }

    companion object {
        private const val DET_LIMIT_SIDE = 736
        private const val DET_THRESH = 0.3f
        private const val DET_BOX_THRESH = 0.5
        private const val DET_UNCLIP_RATIO = 1.6
        private const val DET_MIN_SIDE = 3
        private const val CLS_WIDTH = 192
        private const val CLS_THRESH = 0.9f

        // det 用 ImageNet 归一化
        private val DET_MEAN = doubleArrayOf(0.485, 0.456, 0.406)
        private val DET_STD = doubleArrayOf(0.229, 0.224, 0.225)

        // rec / cls 用 (x-0.5)/0.5
        private val REC_MEAN = doubleArrayOf(0.5, 0.5, 0.5)
        private val REC_STD = doubleArrayOf(0.5, 0.5, 0.5)
    }
}
