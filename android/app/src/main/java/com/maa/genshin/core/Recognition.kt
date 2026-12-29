package com.maa.genshin.core

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Range
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt
import kotlin.random.Random

/** 识别算法接口。 */
interface Recognition {
    fun run(image: Mat): List<HitResult>
}

/** 识别上下文（保存命中结果与锚点）。 */
class TaskContext {
    val hits = mutableMapOf<String, List<HitResult>>()
    val anchors = mutableMapOf<String, String>()
    val hitCount = mutableMapOf<String, Int>()
    val data = mutableMapOf<String, Any?>()

    /** 设备控制器。 */
    var controller: Controller? = null

    /** 参考分辨率 → 设备分辨率的缩放系数。 */
    var scaleX: Float = 1f
    var scaleY: Float = 1f

    /** 是否收到停止指令。 */
    @Volatile
    var stopRequested: Boolean = false

    /** 日志回调。 */
    var logger: (String) -> Unit = {}

    /** 当前正在执行的节点名。 */
    @Volatile
    var currentNode: String = ""

    /** 取当前截图（由 Tasker 注入，带缓存）。 */
    var screenshotProvider: (() -> Mat?)? = null

    fun setHits(node: String, results: List<HitResult>) {
        hits[node] = results
    }

    fun lastHit(node: String): HitResult? = hits[node]?.firstOrNull()

    fun count(node: String): Int = hitCount[node] ?: 0

    fun bump(node: String): Int {
        val c = (hitCount[node] ?: 0) + 1
        hitCount[node] = c
        return c
    }
}

/** 识别器工厂：按流水线节点配置构建。 */
object Recognitions {

    fun build(node: PipelineNode, resource: Resource, ctx: TaskContext): Recognition? {
        val params = node.recognitionParams
        return when (node.recognitionType) {
            "DirectHit" -> DirectHitRecognition(params, resource, ctx)
            "Relative" -> RelativeRecognition(params, resource, ctx)
            "TemplateMatch" -> TemplateMatchRecognition(params, resource, ctx)
            "ColorMatch" -> ColorMatchRecognition(params, resource, ctx)
            "OCR" -> OcrRecognition(params, resource, ctx)
            "Custom" -> CustomRecognition(params, resource, ctx)
            else -> {
                Log.w("Recognitions", "未知的识别类型：${node.recognitionType}")
                null
            }
        }
    }

    /** 解析 roi 参数，返回 (裁剪区域, 原图中的位置)。 */
    fun roiOf(image: Mat, params: JSONObject, resource: Resource): Pair<Mat, Box> {
        val full = Box(0, 0, image.cols(), image.rows())
        val raw = params.opt("roi") ?: return image to full
        val box: Box = when (raw) {
            is String -> if (raw.startsWith("@")) resource.layoutBox(raw.substring(1)) ?: full else full
            is JSONArray -> {
                if (raw.length() < 4) full
                else Box(raw.getInt(0), raw.getInt(1), raw.getInt(2), raw.getInt(3))
            }
            else -> full
        }
        val offset = params.optJSONArray("roi_offset")
        var x = box.x
        var y = box.y
        var w = box.w
        var h = box.h
        if (offset != null && offset.length() >= 4) {
            x += offset.getInt(0)
            y += offset.getInt(1)
            w += offset.getInt(2)
            h += offset.getInt(3)
        }
        val x0 = x.coerceIn(0, image.cols())
        val y0 = y.coerceIn(0, image.rows())
        val x1 = (x + w).coerceIn(x0, image.cols())
        val y1 = (y + h).coerceIn(y0, image.rows())
        if (x1 - x0 < 2 || y1 - y0 < 2) return image to Box(x0, y0, 1, 1)
        val crop = image.submat(Range(y0, y1), Range(x0, x1)).clone()
        return crop to Box(x0, y0, x1 - x0, y1 - y0)
    }

    internal fun sortResults(results: MutableList<HitResult>, orderBy: String) {
        when (orderBy) {
            "Horizontal" -> results.sortBy { it.box.x }
            "Vertical" -> results.sortBy { it.box.y }
            "Score" -> results.sortByDescending { it.score }
            "Area" -> results.sortByDescending { it.box.w * it.box.h }
            "Random" -> results.shuffle(Random.Default)
        }
    }
}

/** 恒定命中，用于兜底分支。 */
class DirectHitRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {
    override fun run(image: Mat): List<HitResult> {
        val (_, box) = Recognitions.roiOf(image, params, resource)
        return listOf(HitResult(box, 1f, "DirectHit"))
    }
}

/** 相对坐标命中：按比例给矩形，永远命中。 */
class RelativeRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {
    override fun run(image: Mat): List<HitResult> {
        val arr = params.optJSONArray("rect") ?: params.optJSONArray("roi")
        if (arr == null || arr.length() < 4) {
            val (_, box) = Recognitions.roiOf(image, params, resource)
            return listOf(HitResult(box, 1f, "Relative"))
        }
        val left = arr.getDouble(0)
        val top = arr.getDouble(1)
        val width = arr.getDouble(2)
        val height = arr.getDouble(3)
        val box = Box(
            (left * image.cols()).roundToInt(),
            (top * image.rows()).roundToInt(),
            (width * image.cols()).roundToInt().coerceAtLeast(1),
            (height * image.rows()).roundToInt().coerceAtLeast(1),
        )
        return listOf(HitResult(box, 1f, "Relative"))
    }
}

/** 模板匹配（找图）。 */
class TemplateMatchRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {

    override fun run(image: Mat): List<HitResult> {
        val (crop, origin) = Recognitions.roiOf(image, params, resource)
        val templates = mutableListOf<String>()
        val thresholds = mutableListOf<Float>()

        when (val raw = params.opt("template")) {
            is String -> {
                templates += raw
                thresholds += params.optDouble("threshold", 0.7).toFloat()
            }
            is JSONArray -> {
                val rawThresholds = params.optJSONArray("threshold")
                for (i in 0 until raw.length()) {
                    templates += raw.optString(i)
                    val t = if (rawThresholds != null && i < rawThresholds.length()) {
                        rawThresholds.optDouble(i, 0.7).toFloat()
                    } else {
                        params.optDouble("threshold", 0.7).toFloat()
                    }
                    thresholds += t
                }
            }
            else -> {
                Log.w("TemplateMatch", "缺少 template 参数")
                return emptyList()
            }
        }

        val orderBy = params.optString("order_by", "Horizontal")
        val index = params.optInt("index", 0)
        val results = mutableListOf<HitResult>()

        templates.forEachIndexed { i, name ->
            val template = resource.loadTemplate(name)
            if (template == null) {
                Log.w("TemplateMatch", "模板缺失：$name")
                return@forEachIndexed
            }
            matchOne(crop, template, thresholds[i]).forEach { (box, score) ->
                results += HitResult(
                    Box(box.x + origin.x, box.y + origin.y, box.w, box.h),
                    score,
                    "TemplateMatch($name)",
                )
            }
        }

        Recognitions.sortResults(results, orderBy)
        if (index != 0) {
            if (index in -results.size until results.size) {
                return listOf(results[index])
            }
            return emptyList()
        }
        return results
    }

    /** 在裁剪图里匹配单个模板，返回去重后的命中。 */
    private fun matchOne(crop: Mat, template: Mat, threshold: Float): List<Pair<Box, Float>> {
        if (template.rows() > crop.rows() || template.cols() > crop.cols()) return emptyList()

        // 逐通道纯色的模板用 CCOEFF 会满屏误命中，自动降级平方差
        val flat = isFlat(template)
        val method = if (flat) Imgproc.TM_SQDIFF_NORMED else Imgproc.TM_CCOEFF_NORMED

        val score = Mat()
        try {
            Imgproc.matchTemplate(crop, template, score, method)
        } catch (t: Throwable) {
            Log.w("TemplateMatch", "匹配异常", t)
            return emptyList()
        }

        // 统一成「越大越像」的分数图
        val binary = Mat()
        if (flat) {
            Core.subtract(Mat.ones(score.size(), score.type()), score, binary)
            Imgproc.threshold(binary, binary, threshold.toDouble(), 255.0, Imgproc.THRESH_BINARY)
        } else {
            Imgproc.threshold(score, binary, threshold.toDouble(), 255.0, Imgproc.THRESH_BINARY)
        }

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        try {
            Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        } catch (t: Throwable) {
            Log.w("TemplateMatch", "找峰失败", t)
        }

        val candidates = mutableListOf<Pair<Box, Float>>()
        for (contour in contours) {
            val rect = Imgproc.boundingRect(contour)
            if (rect.width < 1 || rect.height < 1) continue
            val region = score.submat(Rect(rect.x, rect.y, rect.width, rect.height))
            val result = Core.minMaxLoc(region)
            val peakX = rect.x + result.maxLoc.x.toInt()
            val peakY = rect.y + result.maxLoc.y.toInt()
            val value = if (flat) 1f - result.maxVal.toFloat() else result.maxVal.toFloat()
            candidates += Box(peakX, peakY, template.cols(), template.rows()) to value
        }

        // 非极大值抑制：把同一目标周围的相邻峰合并
        val picked = mutableListOf<Pair<Int, Int>>()
        val out = mutableListOf<Pair<Box, Float>>()
        for (item in candidates.sortedByDescending { it.second }) {
            val minDx = maxOf(4, (template.cols() * 0.6).toInt())
            val minDy = maxOf(4, (template.rows() * 0.6).toInt())
            val dup = picked.any { Math.abs(it.first - item.first.x) < minDx && Math.abs(it.second - item.first.y) < minDy }
            if (dup) continue
            picked += item.first.x to item.first.y
            out += item
        }
        return out
    }

    /** 模板是否每个通道都是纯色。 */
    private fun isFlat(mat: Mat): Boolean {
        return try {
            val mean = org.opencv.core.MatOfDouble()
            val std = org.opencv.core.MatOfDouble()
            Core.meanStdDev(mat, mean, std)
            var maxStd = 0.0
            for (i in 0 until std.channels()) {
                val v = std.get(0, i)[0]
                if (v > maxStd) maxStd = v
            }
            maxStd < 1.0
        } catch (t: Throwable) {
            false
        }
    }
}

/** 颜色匹配（找色）。 */
class ColorMatchRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {
    override fun run(image: Mat): List<HitResult> {
        val (crop, origin) = Recognitions.roiOf(image, params, resource)
        val lower = params.optJSONArray("lower") ?: return emptyList()
        val upper = params.optJSONArray("upper") ?: return emptyList()
        val method = params.optInt("method", 4)
        val minCount = params.optInt("count", 1)

        val source: Mat = when (method) {
            40 -> Mat().also { Imgproc.cvtColor(crop, it, Imgproc.COLOR_BGR2HSV) }
            6 -> Mat().also { Imgproc.cvtColor(crop, it, Imgproc.COLOR_BGR2GRAY) }
            else -> crop
        }

        val mask = Mat()
        val lo = org.opencv.core.Scalar(lower.getDouble(0), lower.getDouble(1), lower.getDouble(2))
        val hi = org.opencv.core.Scalar(upper.getDouble(0), upper.getDouble(1), upper.getDouble(2))
        Core.inRange(source, lo, hi, mask)

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)

        val results = mutableListOf<HitResult>()
        for (contour in contours) {
            val rect = Imgproc.boundingRect(contour)
            if (rect.width * rect.height < minCount) continue
            results += HitResult(
                Box(rect.x + origin.x, rect.y + origin.y, rect.width, rect.height),
                1f,
                "ColorMatch",
            )
        }
        Recognitions.sortResults(results, params.optString("order_by", "Horizontal"))
        return results
    }
}

/** OCR 识别（引擎在 OcrEngine 中实现）。 */
class OcrRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {
    override fun run(image: Mat): List<HitResult> {
        val (crop, origin) = Recognitions.roiOf(image, params, resource)
        val engine = OcrEngines.instance() ?: return emptyList()
        return engine.recognize(crop).map { (text, box, score) ->
            HitResult(Box(box.x + origin.x, box.y + origin.y, box.w, box.h), score, text)
        }
    }
}

/** 自定义识别（Python 回调的 Android 对应物）。 */
class CustomRecognition(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Recognition {
    override fun run(image: Mat): List<HitResult> {
        val name = params.optString("name", "")
        val callback = CustomRegistry.recognitions[name] ?: run {
            Log.w("CustomRecognition", "未注册的自定义识别：$name")
            return emptyList()
        }
        return try {
            callback(image, ctx)
        } catch (t: Throwable) {
            Log.e("CustomRecognition", "自定义识别异常", t)
            emptyList()
        }
    }
}

/** 自定义识别/动作注册表。 */
object CustomRegistry {
    val recognitions = mutableMapOf<String, (Mat, TaskContext) -> List<HitResult>>()
    val actions = mutableMapOf<String, (TaskContext, JSONObject) -> Boolean>()
}
