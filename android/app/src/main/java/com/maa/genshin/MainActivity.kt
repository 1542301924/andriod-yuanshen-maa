package com.maa.genshin

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.maa.genshin.core.OcrEngines
import com.maa.genshin.core.ShizukuController
import com.maa.genshin.service.AutomationService
import com.maa.genshin.tasks.Registry
import rikka.shizuku.Shizuku

/**
 * 主界面：Shizuku 状态、日常项目选择、启动/停止、日志。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var shizukuState: TextView
    private lateinit var deviceState: TextView
    private lateinit var logView: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        runOnUiThread { refreshShizukuState() }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshShizukuState() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        OcrEngines.init(this)

        shizukuState = findViewById(R.id.shizuku_state)
        deviceState = findViewById(R.id.device_state)
        logView = findViewById(R.id.log_view)
        startButton = findViewById(R.id.btn_start)
        stopButton = findViewById(R.id.btn_stop)

        findViewById<Button>(R.id.btn_shizuku).setOnClickListener { requestShizuku() }
        findViewById<Button>(R.id.btn_overlay).setOnClickListener { requestOverlay() }
        findViewById<Button>(R.id.btn_capture).setOnClickListener {
            startActivity(Intent(this, com.maa.genshin.ui.CaptureActivity::class.java))
        }
        startButton.setOnClickListener {
            AutomationService.start(this, "commission")
            startButton.isEnabled = false
        }
        stopButton.setOnClickListener {
            AutomationService.stop(this)
        }

        Shizuku.addBinderReceivedListener(binderListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        refreshShizukuState()
        renderTasks()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuState()
    }

    // -- 界面 ---------------------------------------------------------------

    private fun renderTasks() {
        val container = findViewById<android.widget.LinearLayout>(R.id.task_container)
        container.removeAllViews()
        Registry.list().forEach { item ->
            val row = layoutInflater.inflate(R.layout.item_task, container, false)
            row.findViewById<TextView>(R.id.task_title).text = item.title
            row.findViewById<TextView>(R.id.task_desc).text = item.desc
            row.findViewById<android.widget.CheckBox>(R.id.task_check).isChecked = item.enabled
            container.addView(row)
        }
    }

    private fun refreshShizukuState() {
        val controller = ShizukuController()
        val ready = controller.isReady()
        shizukuState.text = if (ready) "Shizuku 已就绪" else "Shizuku 未就绪（未运行或未授权）"
        if (ready) {
            val (w, h) = controller.screenSize()
            deviceState.text = "设备分辨率：${w}×$h"
        } else {
            deviceState.text = "设备分辨率：未知"
        }
        startButton.isEnabled = ready && !AutomationService.running
        stopButton.isEnabled = AutomationService.running
    }

    private fun requestShizuku() {
        if (Shizuku.pingBinder()) {
            if (Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                refreshShizukuState()
            } else {
                Shizuku.requestPermission(100)
            }
        } else {
            shizukuState.text = "Shizuku 未运行：请先启动 Shizuku / Sui"
        }
    }

    private fun requestOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshShizukuState()
    }

    /** 定时刷新日志与状态。 */
    private val poller = object : Thread() {
        override fun run() {
            while (!isInterrupted) {
                runOnUiThread {
                    val lines = AutomationService.logs()
                    logView.text = lines.takeLast(200).joinToString("\n")
                    val status = AutomationService.status
                    if (status != lastStatus) {
                        lastStatus = status
                        startButton.isEnabled = ShizukuController().isReady() && !AutomationService.running
                        stopButton.isEnabled = AutomationService.running
                    }
                }
                try {
                    sleep(1000)
                } catch (e: InterruptedException) {
                    interrupt()
                }
            }
        }
    }

    private var lastStatus = ""

    override fun onStart() {
        super.onStart()
        poller.start()
    }

    override fun onStop() {
        poller.interrupt()
        super.onStop()
    }
}
