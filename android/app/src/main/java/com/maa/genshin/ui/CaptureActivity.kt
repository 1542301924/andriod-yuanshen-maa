package com.maa.genshin.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.maa.genshin.R
import com.maa.genshin.core.GamePackage
import com.maa.genshin.core.OcrEngines
import com.maa.genshin.core.ShizukuController
import com.maa.genshin.core.TemplateCatalog
import com.maa.genshin.core.TemplateStore
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * 模板采集 / 坐标标定。
 *
 * 采集流程（解决「App 在前台截不到游戏画面」的问题）：
 * 1. 用户先在游戏里把界面摆到要采集的位置，然后切回本 App；
 * 2. 点「截取游戏画面」：用 Shizuku 把游戏切回前台（游戏会恢复到你离开时的界面），
 *    等画面稳定后执行 `screencap`，再把本 App 切回前台显示这张截图；
 * 3. 框选目标 → 选模板名 → 保存。
 *
 * 截图直接来自设备（原生分辨率），框选后保存的模板与运行时画面 1:1 对应，
 * 不需要任何缩放。
 */
class CaptureActivity : AppCompatActivity() {

    private lateinit var imageView: SelectionImageView
    private lateinit var templateSpinner: Spinner
    private lateinit var layoutSpinner: Spinner
    private lateinit var hintView: TextView
    private lateinit var progressView: TextView
    private lateinit var essentialOnly: CheckBox

    private var gamePkg: String = ""
    private var captureJob: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_capture)
        TemplateStore.init(applicationContext)
        OcrEngines.init(this)
        ShizukuController.ensureOpenCv()

        imageView = findViewById(R.id.capture_image)
        templateSpinner = findViewById(R.id.template_spinner)
        layoutSpinner = findViewById(R.id.layout_spinner)
        hintView = findViewById(R.id.capture_hint)
        progressView = findViewById(R.id.capture_progress)
        essentialOnly = findViewById(R.id.capture_essential_only)

        gamePkg = GamePackage.detect(packageManager)

        essentialOnly.isChecked = true
        essentialOnly.setOnCheckedChangeListener { _, _ -> refreshTemplateSpinner() }
        refreshTemplateSpinner()

        layoutSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            LayoutCatalog.names().map { "$it  ·  ${LayoutCatalog.describe(it)}" },
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        findViewById<Button>(R.id.btn_capture_refresh).setOnClickListener { captureFromGame() }
        findViewById<Button>(R.id.btn_capture_save).setOnClickListener { saveTemplate() }
        findViewById<Button>(R.id.btn_capture_point).setOnClickListener { savePoint() }

        imageView.onPointSelected = { point ->
            hintView.text = "已选点 (${point.x}, ${point.y})，点「记录坐标」保存"
        }
        imageView.onSelectionChanged = { rect ->
            hintView.text = if (rect == null) {
                "拖拽框选目标"
            } else {
                "选区 ${rect.width().toInt()}×${rect.height().toInt()}，点「保存模板」"
            }
        }

        // 恢复上一次采集的截图
        loadLastShot()
    }

    // -- 模板清单 -----------------------------------------------------------

    private fun refreshTemplateSpinner() {
        val source = if (essentialOnly.isChecked) {
            TemplateCatalog.essential()
        } else {
            TemplateCatalog.all()
        }
        templateSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            source.map { "${it.name}  ·  ${it.screen} · ${it.desc}" },
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        updateProgress()
    }

    private fun updateProgress() {
        val collected = TemplateStore.list().map { it.removeSuffix(".png") }.toSet()
        val all = TemplateCatalog.names().size
        val essential = TemplateCatalog.essential().size
        val essentialDone = TemplateCatalog.essential().count { collected.contains(it.name) }
        progressView.text = "已采集 ${collected.size} / $all　（每日委托必需 $essentialDone / $essential）"
    }

    // -- 截图 ---------------------------------------------------------------

    /**
     * 把游戏切到前台再截图。
     *
     * Android 的 `screencap` 抓的是当前显示的界面，所以必须让游戏在前台。
     * 用 `am start` 拉起游戏的启动 Intent 会恢复它原有的任务栈，
     * 用户离开时的界面还在。
     */
    private fun captureFromGame() {
        if (captureJob?.isAlive == true) {
            Toast.makeText(this, "正在截图中…", Toast.LENGTH_SHORT).show()
            return
        }
        val controller = ShizukuController()
        if (!controller.isReady()) {
            hintView.text = "Shizuku 未就绪，无法截图"
            Toast.makeText(this, "Shizuku 未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        if (gamePkg.isEmpty()) {
            hintView.text = "未检测到原神客户端"
            Toast.makeText(this, "未检测到原神客户端", Toast.LENGTH_SHORT).show()
            return
        }

        hintView.text = "正在切回游戏并截图…"
        captureJob = Thread {
            try {
                // 1) 把游戏切回前台（恢复用户离开时的界面）
                controller.shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $gamePkg")
                Thread.sleep(2500)

                // 2) 等游戏真正在前台
                var waited = 0
                while (waited < 8000) {
                    if (controller.foregroundPackage().startsWith(gamePkg)) break
                    Thread.sleep(500)
                    waited += 500
                }
                Thread.sleep(800)

                // 3) 截图
                val mat = controller.screencap()
                if (mat == null) {
                    runOnUiThread { hintView.text = "截图失败" }
                    return@Thread
                }

                val bitmap = matToBitmap(mat)
                cacheShot(bitmap)

                // 4) 把本 App 切回前台，截图在回到前台后显示
                runOnUiThread {
                    bringToFront()
                    showShot(bitmap)
                    hintView.text = "截图成功，框选目标后保存模板"
                }
            } catch (t: Throwable) {
                runOnUiThread { hintView.text = "截图异常：${t.message}" }
            }
        }.apply {
            name = "capture"
            isDaemon = true
            start()
        }
    }

    /** 把本 Activity 切回前台（截图时游戏抢了前台）。 */
    private fun bringToFront() {
        startActivity(
            Intent(this, CaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
    }

    private fun matToBitmap(mat: Mat): Bitmap {
        val rgba = Mat()
        Imgproc.cvtColor(mat, rgba, Imgproc.COLOR_BGR2RGBA)
        val bitmap = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, bitmap)
        rgba.release()
        return bitmap
    }

    /** 把截图缓存到文件，下次进入时可以直接用。 */
    private fun cacheShot(bitmap: Bitmap) {
        val file = java.io.File(cacheDir, "last_shot.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun loadLastShot() {
        val file = java.io.File(cacheDir, "last_shot.png")
        if (!file.exists()) return
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return
        imageView.bitmap = bitmap
        updateProgress()
    }

    private fun showShot(bitmap: Bitmap) {
        imageView.bitmap = bitmap
        imageView.clearSelection()
        updateProgress()
    }

    // -- 保存 ---------------------------------------------------------------

    private fun saveTemplate() {
        val name = templateSpinner.selectedItem?.toString()?.substringBefore("  ·  ") ?: return
        val crop = imageView.cropSelection()
        if (crop == null) {
            Toast.makeText(this, "请先框选目标区域", Toast.LENGTH_SHORT).show()
            return
        }
        if (TemplateStore.save(name, crop)) {
            Toast.makeText(this, "已保存 $name", Toast.LENGTH_SHORT).show()
            updateProgress()
        } else {
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun savePoint() {
        val name = layoutSpinner.selectedItem?.toString()?.substringBefore("  ·  ") ?: return
        val point = imageView.point
        val bitmap = imageView.bitmap
        if (point == null || bitmap == null) {
            Toast.makeText(this, "请先点击要记录的位置", Toast.LENGTH_SHORT).show()
            return
        }
        TemplateStore.setLayoutPoint(name, point.x.toDouble() / bitmap.width, point.y.toDouble() / bitmap.height)
        Toast.makeText(this, "已记录坐标 $name", Toast.LENGTH_SHORT).show()
    }
}

/** 可标定的坐标点清单。 */
object LayoutCatalog {
    private val items = linkedMapOf(
        "paimon_menu" to "左上角派蒙头像（打开菜单）",
        "btn_attack" to "右下角普攻按钮",
        "btn_skill" to "右下角元素战技按钮",
        "btn_burst" to "右下角元素爆发按钮",
        "btn_map" to "右侧功能栏·地图",
        "btn_character" to "右侧功能栏·角色",
        "btn_bag" to "右侧功能栏·背包",
        "btn_quest" to "右侧功能栏·任务",
        "btn_event" to "右侧功能栏·活动",
        "btn_shop" to "右侧功能栏·商城",
    )

    fun names(): List<String> = items.keys.toList()

    fun describe(name: String): String = items[name] ?: ""
}
