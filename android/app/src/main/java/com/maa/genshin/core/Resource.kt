package com.maa.genshin.core

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONObject
import org.opencv.android.Utils
import org.opencv.core.Mat

/**
 * 资源管理：流水线节点、找图模板、坐标布局表。
 *
 * 全部从 APK 的 assets 读取：
 * - pipeline 目录下的 json：流水线（协议与 MaaFramework 一致）
 * - image 目录下的 png：找图模板（按参考分辨率裁剪）
 * - layout.json：比例坐标表
 */
class Resource(private val assets: AssetManager) {

    companion object {
        private const val TAG = "Resource"
    }

    /** 参考分辨率：设备原生分辨率，保证模板 1:1 匹配。 */
    var referenceResolution: Pair<Int, Int> = 2414 to 1080

    lateinit var pipeline: Pipeline
        private set

    /** 比例坐标点：name -> [x, y] */
    val layoutPoints: MutableMap<String, DoubleArray> = mutableMapOf()

    /** 比例坐标区域：name -> [left, top, width, height] */
    val layoutRois: MutableMap<String, DoubleArray> = mutableMapOf()

    /** 用户标定的坐标覆盖，优先级高于 assets。 */
    private val overridePoints: MutableMap<String, DoubleArray> = mutableMapOf()
    private val overrideRois: MutableMap<String, DoubleArray> = mutableMapOf()

    private val templateCache = mutableMapOf<String, Mat?>()

    fun load() {
        loadLayout()
        loadOverrides()
        loadPipeline()
    }

    // -- 布局表 -------------------------------------------------------------

    private fun loadLayout() {
        val json = readAsset("layout.json") ?: return
        try {
            val obj = JSONObject(json)
            obj.optJSONObject("points")?.let { points ->
                points.keys().forEach { key ->
                    val arr = points.optJSONArray(key) ?: return@forEach
                    if (arr.length() >= 2) {
                        layoutPoints[key] = doubleArrayOf(arr.getDouble(0), arr.getDouble(1))
                    }
                }
            }
            obj.optJSONObject("rois")?.let { rois ->
                rois.keys().forEach { key ->
                    val arr = rois.optJSONArray(key) ?: return@forEach
                    if (arr.length() >= 4) {
                        layoutRois[key] = doubleArrayOf(
                            arr.getDouble(0), arr.getDouble(1), arr.getDouble(2), arr.getDouble(3),
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "解析 layout.json 失败", t)
        }
    }

    /** 加载用户标定的坐标覆盖。 */
    private fun loadOverrides() {
        overridePoints.clear()
        overrideRois.clear()
        val root = TemplateStore.layoutOverride() ?: return
        root.optJSONObject("points")?.let { points ->
            points.keys().forEach { key ->
                val arr = points.optJSONArray(key) ?: return@forEach
                if (arr.length() >= 2) {
                    overridePoints[key] = doubleArrayOf(arr.getDouble(0), arr.getDouble(1))
                }
            }
        }
        root.optJSONObject("rois")?.let { rois ->
            rois.keys().forEach { key ->
                val arr = rois.optJSONArray(key) ?: return@forEach
                if (arr.length() >= 4) {
                    overrideRois[key] = doubleArrayOf(
                        arr.getDouble(0), arr.getDouble(1), arr.getDouble(2), arr.getDouble(3),
                    )
                }
            }
        }
        Log.i(TAG, "已加载 ${overridePoints.size + overrideRois.size} 项坐标覆盖")
    }

    /** 取布局表中的矩形（参考分辨率下的像素）。 */
    fun layoutBox(name: String): Box? {
        val (w, h) = referenceResolution
        overrideRois[name]?.let { r ->
            return Box(
                Math.round(r[0] * w).toInt(),
                Math.round(r[1] * h).toInt(),
                Math.max(1, Math.round(r[2] * w).toInt()),
                Math.max(1, Math.round(r[3] * h).toInt()),
            )
        }
        layoutRois[name]?.let { r ->
            return Box(
                Math.round(r[0] * w).toInt(),
                Math.round(r[1] * h).toInt(),
                Math.max(1, Math.round(r[2] * w).toInt()),
                Math.max(1, Math.round(r[3] * h).toInt()),
            )
        }
        (overridePoints[name] ?: layoutPoints[name])?.let { p ->
            return Box(Math.round(p[0] * w).toInt(), Math.round(p[1] * h).toInt(), 1, 1)
        }
        return null
    }

    // -- 流水线 -------------------------------------------------------------

    private fun loadPipeline() {
        val merged = mutableMapOf<String, JSONObject>()
        val files = try {
            assets.list("pipeline") ?: emptyArray()
        } catch (t: Throwable) {
            emptyArray()
        }
        files.filter { it.endsWith(".json") }.sorted().forEach { name ->
            val text = readAsset("pipeline/$name") ?: return@forEach
            try {
                val obj = JSONObject(text)
                val nodes = obj.optJSONObject("pipeline") ?: obj
                nodes.keys().forEach { key ->
                    val node = nodes.optJSONObject(key) ?: return@forEach
                    val existing = merged[key]
                    if (existing == null) {
                        merged[key] = node
                    } else {
                        // 同名节点做字典合并，后加载的字段覆盖先加载的
                        node.keys().forEach { k -> existing.put(k, node.get(k)) }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "解析 $name 失败", t)
            }
        }
        pipeline = Pipeline(merged.mapValues { (key, value) -> PipelineNode(key, value) })
        Log.i(TAG, "已加载 ${pipeline.names.size} 个流水线节点")
    }

    private fun readAsset(path: String): String? = try {
        assets.open(path).bufferedReader().use { it.readText() }
    } catch (t: Throwable) {
        Log.e(TAG, "读取资源 $path 失败", t)
        null
    }

    // -- 模板 ---------------------------------------------------------------

    fun normalizeTemplateName(name: String): String {
        if (name.isEmpty()) return name
        val base = name.substringAfterLast('/')
        return if (base.contains('.')) name else "$name.png"
    }

    /**
     * 读取模板（Mat）。
     *
     * 优先使用用户采集的模板（应用私有目录，原生分辨率），
     * 其次是 APK 内置的模板。两者都按 BGR 三通道返回，与截图一致。
     */
    fun loadTemplate(name: String): Mat? {
        if (name.isEmpty()) return null
        val key = normalizeTemplateName(name)
        if (templateCache.containsKey(key)) return templateCache[key]
        var mat: Mat? = null

        // 1) 用户采集的模板
        try {
            val bitmap = TemplateStore.bitmap(key)
            if (bitmap != null) {
                val rgba = Mat()
                Utils.bitmapToMat(bitmap, rgba)
                mat = Mat()
                org.opencv.imgproc.Imgproc.cvtColor(rgba, mat, org.opencv.imgproc.Imgproc.COLOR_RGBA2BGR)
                rgba.release()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "读取用户模板失败：$key", t)
        }

        // 2) APK 内置模板
        if (mat == null) {
            try {
                assets.open("image/$key").use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        val rgba = Mat()
                        Utils.bitmapToMat(bitmap, rgba)
                        mat = Mat()
                        org.opencv.imgproc.Imgproc.cvtColor(rgba, mat, org.opencv.imgproc.Imgproc.COLOR_RGBA2BGR)
                        rgba.release()
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "模板缺失：$key")
            }
        }

        templateCache[key] = mat
        return mat
    }

    /** 已采集的模板列表。 */
    fun listTemplates(): List<String> = try {
        assets.list("image")?.filter { it.endsWith(".png") } ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }
}
