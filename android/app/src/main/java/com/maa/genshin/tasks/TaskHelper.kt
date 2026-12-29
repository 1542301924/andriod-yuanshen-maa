package com.maa.genshin.tasks

import com.maa.genshin.core.Box
import com.maa.genshin.core.Controller
import com.maa.genshin.core.HitResult
import com.maa.genshin.core.Resource
import com.maa.genshin.core.TaskContext
import com.maa.genshin.core.TemplateMatchRecognition
import com.maa.genshin.core.toDevice
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Mat

/** 给具体日常任务用的操作助手。 */
class TaskHelper(
    val ctx: TaskContext,
    val resource: Resource,
    val controller: Controller,
) {

    fun sleep(ms: Long) = Thread.sleep(ms)

    fun screenshot(): Mat? = ctx.screenshotProvider?.invoke()

    // -- 找图 ---------------------------------------------------------------

    /** 查找模板，返回参考分辨率下的矩形。 */
    fun findTemplate(
        name: String,
        roi: IntArray? = null,
        threshold: Float = 0.7f,
        timeoutMs: Long = 0,
    ): Box? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val image = screenshot()
            if (image != null) {
                val params = JSONObject()
                params.put("template", name)
                params.put("threshold", threshold)
                if (roi != null) params.put("roi", JSONArray(roi.toList()))
                val hits = try {
                    TemplateMatchRecognition(params, resource, ctx).run(image)
                } catch (t: Throwable) {
                    emptyList()
                }
                if (hits.isNotEmpty()) return hits.first().box
            }
            if (System.currentTimeMillis() >= deadline) return null
            sleep(400)
        }
    }

    fun exists(name: String, roi: IntArray? = null, threshold: Float = 0.7f): Boolean =
        findTemplate(name, roi, threshold, 0) != null

    /** 任意一个模板存在即返回 true。一次截图匹配全部候选，避免多次抓屏。 */
    fun existsAny(names: List<String>, roi: IntArray? = null, threshold: Float = 0.7f): Boolean {
        if (names.isEmpty()) return false
        val image = screenshot() ?: return false
        val params = JSONObject()
        params.put("template", JSONArray(names.toList()))
        params.put("threshold", threshold)
        if (roi != null) params.put("roi", JSONArray(roi.toList()))
        val hits = try {
            TemplateMatchRecognition(params, resource, ctx).run(image)
        } catch (t: Throwable) {
            emptyList()
        }
        return hits.isNotEmpty()
    }

    fun ocr(roi: IntArray? = null): List<HitResult> {
        val image = screenshot() ?: return emptyList()
        val params = JSONObject()
        if (roi != null) params.put("roi", JSONArray(roi.toList()))
        return com.maa.genshin.core.OcrRecognition(params, resource, ctx).run(image)
    }

    fun ocrText(roi: IntArray? = null): String = ocr(roi).joinToString(" ") { it.detail }

    // -- 点击 ---------------------------------------------------------------

    fun clickBox(box: Box): Boolean {
        val (dx, dy) = ctx.toDevice(box.centerX, box.centerY)
        ctx.logger("点击 ($dx, $dy)")
        return controller.click(dx, dy)
    }

    fun clickTemplate(
        name: String,
        timeoutMs: Long = 8000,
        roi: IntArray? = null,
        threshold: Float = 0.7f,
        required: Boolean = true,
    ): Boolean {
        val box = findTemplate(name, roi, threshold, timeoutMs)
        if (box == null) {
            ctx.logger(if (required) "未找到模板：$name" else "未找到模板（跳过）：$name")
            return !required
        }
        return clickBox(box)
    }

    /** 点击布局表中登记的坐标。 */
    fun clickLayout(name: String, required: Boolean = true): Boolean {
        val box = resource.layoutBox(name)
        if (box == null) {
            ctx.logger(if (required) "布局项未标定：$name" else "布局项未标定（跳过）：$name")
            return !required
        }
        return clickBox(box)
    }

    fun back(times: Int = 1) {
        repeat(times) {
            controller.shell("input keyevent KEYCODE_BACK")
            sleep(800)
        }
    }

    /** 关闭常见弹窗。 */
    fun closePopups(rounds: Int = 3): Int {
        var closed = 0
        for (i in 0 until rounds) {
            var hit = false
            for (name in listOf("btn_close", "popup_confirm")) {
                if (exists(name)) {
                    clickTemplate(name, timeoutMs = 0)
                    closed++
                    hit = true
                    sleep(600)
                    break
                }
            }
            if (!hit) break
        }
        return closed
    }
}
