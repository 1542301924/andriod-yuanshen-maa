package com.maa.genshin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.maa.genshin.MainActivity
import com.maa.genshin.R
import com.maa.genshin.core.OcrEngines
import com.maa.genshin.core.Resource
import com.maa.genshin.core.ShizukuController
import com.maa.genshin.core.Tasker
import com.maa.genshin.core.TemplateStore
import com.maa.genshin.tasks.Registry

/**
 * 执行自动化任务的前台服务。
 *
 * 游戏在前台，本服务在后台跑识别与点击，通过悬浮窗显示状态。
 */
class AutomationService : Service() {

    companion object {
        const val ACTION_START = "com.maa.genshin.START"
        const val ACTION_STOP = "com.maa.genshin.STOP"
        const val EXTRA_TASK = "task"

        private const val CHANNEL_ID = "automation"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var status: String = "空闲"

        @Volatile
        var running: Boolean = false

        private val logBuffer = ArrayDeque<String>()

        @Synchronized
        fun appendLog(line: String) {
            logBuffer.addLast(line)
            while (logBuffer.size > 500) logBuffer.removeFirst()
        }

        @Synchronized
        fun logs(): List<String> = logBuffer.toList()

        fun start(context: android.content.Context, taskKey: String = "commission") {
            val intent = Intent(context, AutomationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TASK, taskKey)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: android.content.Context) {
            val intent = Intent(context, AutomationService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }

    private var worker: Thread? = null
    private var tasker: Tasker? = null
    private var panel: FloatingPanel? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("准备中"))
        panel = FloatingPanel(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val taskKey = intent.getStringExtra(EXTRA_TASK) ?: "commission"
                startTask(taskKey)
            }
            ACTION_STOP -> stopTask()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        tasker?.requestStop()
        panel?.destroy()
        super.onDestroy()
    }

    // -- 任务 ---------------------------------------------------------------

    private fun startTask(taskKey: String) {
        if (running) {
            appendLog("已有任务在运行")
            return
        }
        val controller = ShizukuController()
        if (!controller.isReady()) {
            status = "Shizuku 未就绪"
            appendLog("Shizuku 未授权或未运行，无法执行")
            updateNotification(status)
            panel?.update(status)
            return
        }
        ShizukuController.ensureOpenCv()
        TemplateStore.init(applicationContext)
        // OCR 模型在后台加载，这里等它就绪，避免任务跑到一半才发现没有引擎
        OcrEngines.init(applicationContext)
        if (!OcrEngines.awaitReady()) {
            appendLog("OCR 模型加载超时，文字识别不可用")
        }

        val resource = Resource(assets)
        resource.load()
        val (w, h) = controller.screenSize()
        resource.referenceResolution = w to h
        Registry.register(resource)

        val newTasker = Tasker(resource, controller)
        newTasker.ctx.logger = { line ->
            Log.i("MaaGenshin", line)
            appendLog(line)
            panel?.update(status)
        }
        tasker = newTasker
        val item = Registry.find(taskKey)
        if (item == null) {
            appendLog("未知任务：$taskKey")
            running = false
            status = "失败"
            return
        }
        if (!newTasker.postTask(item.entry)) {
            appendLog("流水线入口不存在：${item.entry}")
            running = false
            status = "失败"
            return
        }

        running = true
        status = "运行中"
        updateNotification("${item.title}运行中")
        panel?.update(status)
        panel?.show()

        worker = Thread {
            val result = try {
                newTasker.run()
            } catch (t: Throwable) {
                Log.e("AutomationService", "任务异常", t)
                appendLog("任务异常：${t.message}")
                Tasker.FAILED
            }
            running = false
            status = when (result) {
                Tasker.SUCCESS -> "已完成"
                Tasker.STOPPED -> "已停止"
                else -> "失败"
            }
            appendLog("任务结束：$status")
            updateNotification("${item.title}$status")
            panel?.update(status)
        }.also { it.start() }
    }

    private fun stopTask() {
        tasker?.requestStop()
        appendLog("收到停止指令")
        status = "停止中"
        panel?.update(status)
    }

    // -- 通知 ---------------------------------------------------------------

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Maa 原神助手")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        mainHandler.post {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }
}
