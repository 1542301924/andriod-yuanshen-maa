package com.maa.genshin.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 用户采集的模板与坐标覆盖。
 *
 * APK 里的 assets 是只读的，采集结果保存在应用私有目录：
 * - templates 目录下的 png：找图模板（原生分辨率，像素精确）
 * - layout.json：坐标覆盖（相对比例）
 */
object TemplateStore {

    private const val TAG = "TemplateStore"

    private lateinit var templateDir: File
    private lateinit var layoutFile: File

    fun init(context: Context) {
        templateDir = File(context.filesDir, "templates").apply { mkdirs() }
        layoutFile = File(context.filesDir, "layout.json")
    }

    // -- 模板 ---------------------------------------------------------------

    fun list(): List<String> =
        templateDir.listFiles()?.filter { it.name.endsWith(".png") }?.map { it.name }?.sorted() ?: emptyList()

    fun exists(name: String): Boolean = File(templateDir, normalize(name)).exists()

    fun bitmap(name: String): Bitmap? {
        val file = File(templateDir, normalize(name))
        if (!file.exists()) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (t: Throwable) {
            Log.w(TAG, "读取模板失败：$name", t)
            null
        }
    }

    fun save(name: String, bitmap: Bitmap): Boolean = try {
        templateDir.mkdirs()
        val file = File(templateDir, normalize(name))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    } catch (t: Throwable) {
        Log.e(TAG, "保存模板失败：$name", t)
        false
    }

    fun delete(name: String) {
        File(templateDir, normalize(name)).delete()
    }

    private fun normalize(name: String): String =
        if (name.contains('.')) name else "$name.png"

    // -- 坐标覆盖 -----------------------------------------------------------

    /** 返回 name -> 比例值；没有覆盖时返回 null。 */
    fun layoutOverride(): JSONObject? = try {
        if (layoutFile.exists()) JSONObject(layoutFile.readText()) else null
    } catch (t: Throwable) {
        Log.w(TAG, "读取坐标覆盖失败", t)
        null
    }

    fun setLayoutPoint(name: String, x: Double, y: Double) {
        val root = layoutOverride() ?: JSONObject()
        val points = root.optJSONObject("points") ?: JSONObject().also { root.put("points", it) }
        points.put(name, org.json.JSONArray().put(x).put(y))
        saveLayout(root)
    }

    fun setLayoutRoi(name: String, left: Double, top: Double, width: Double, height: Double) {
        val root = layoutOverride() ?: JSONObject()
        val rois = root.optJSONObject("rois") ?: JSONObject().also { root.put("rois", it) }
        rois.put(name, org.json.JSONArray().put(left).put(top).put(width).put(height))
        saveLayout(root)
    }

    private fun saveLayout(root: JSONObject) {
        try {
            layoutFile.writeText(root.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "保存坐标覆盖失败", t)
        }
    }
}
