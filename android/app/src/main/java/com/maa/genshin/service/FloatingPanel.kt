package com.maa.genshin.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.maa.genshin.R

/**
 * 悬浮窗：游戏在前台时也能看到任务状态并一键停止。
 */
@SuppressLint("InflateParams")
class FloatingPanel(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null
    private var statusView: TextView? = null

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        },
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 30
        y = 220
    }

    fun show() {
        if (view != null) return
        try {
            val inflated = LayoutInflater.from(context).inflate(R.layout.floating_panel, null)
            statusView = inflated.findViewById(R.id.float_status)
            inflated.findViewById<View>(R.id.float_stop).setOnClickListener {
                AutomationService.stop(context)
            }
            windowManager.addView(inflated, params)
            view = inflated
        } catch (t: Throwable) {
            // 没有悬浮窗权限时忽略，任务仍可运行
            view = null
        }
    }

    fun update(text: String) {
        statusView?.text = text
    }

    fun destroy() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
    }
}
