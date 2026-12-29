package com.maa.genshin.core

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.util.Log
import moe.shizuku.server.IShizukuService
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import rikka.shizuku.Shizuku

/**
 * 通过 Shizuku 拿到 shell 权限后，直接执行 `screencap` / `input` 等命令。
 *
 * 与 MaaFramework 的 ADB 控制器同构：命令完全一致，只是把
 * `adb shell xxx` 换成了 Shizuku 的进程执行。
 */
class ShizukuController : Controller {

    companion object {
        private const val TAG = "ShizukuController"

        fun ensureOpenCv() {
            if (!OpenCVLoader.initLocal()) {
                Log.e(TAG, "OpenCV 初始化失败")
            }
        }
    }

    /** Shizuku 是否可用且已授权。 */
    fun isReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        Log.w(TAG, "Shizuku 不可用", t)
        false
    }

    // -- 底层执行 -----------------------------------------------------------

    /**
     * 执行命令并返回原始字节（stdout）。
     *
     * 13.x 的 `Shizuku.newProcess` 已改为 private，只能通过 AIDL 拿到进程。
     */
    private fun execBytes(command: String): ByteArray? {
        return try {
            val binder = Shizuku.getBinder() ?: return null
            val service = IShizukuService.Stub.asInterface(binder)
            val process = service.newProcess(command.split(" ").toTypedArray(), null, null)
            val data = ParcelFileDescriptor.AutoCloseInputStream(process.inputStream).use { it.readBytes() }
            process.waitFor()
            data
        } catch (t: Throwable) {
            Log.w(TAG, "执行失败：$command", t)
            null
        }
    }

    // -- 截图 ---------------------------------------------------------------

    override fun screencap(): Mat? {
        val data = execBytes("screencap -p") ?: return null
        if (data.size < 8) return null
        val bitmap: Bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        bitmap.recycle()
        // 统一成 BGR 三通道：模板匹配与 OCR 都按 BGR 处理
        val bgr = Mat()
        org.opencv.imgproc.Imgproc.cvtColor(rgba, bgr, org.opencv.imgproc.Imgproc.COLOR_RGBA2BGR)
        rgba.release()
        return bgr
    }

    // -- 输入 ---------------------------------------------------------------

    override fun click(x: Int, y: Int): Boolean =
        execBytes("input tap $x $y") != null

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        execBytes("input swipe $x1 $y1 $x2 $y2 $durationMs") != null

    override fun longPress(x: Int, y: Int, durationMs: Int): Boolean =
        swipe(x, y, x, y, durationMs)

    // -- 应用 ---------------------------------------------------------------

    override fun startApp(pkg: String): Boolean {
        val cmd = "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        return execBytes(cmd) != null
    }

    override fun stopApp(pkg: String): Boolean {
        val cmd = "am force-stop $pkg"
        return execBytes(cmd) != null
    }

    override fun shell(command: String): String {
        val data = execBytes(command) ?: return ""
        return String(data, Charsets.UTF_8)
    }

    // -- 设备信息 -----------------------------------------------------------

    override fun screenSize(): Pair<Int, Int> {
        val out = shell("wm size")
        // 形如 "Physical size: 2414x1080"
        Regex("(\\d+)x(\\d+)").find(out)?.let {
            return it.groupValues[1].toInt() to it.groupValues[2].toInt()
        }
        return 2414 to 1080
    }

    /** 前台应用包名。 */
    fun foregroundPackage(): String {
        val out = shell("dumpsys activity activities")
        val match = Regex("mResumedActivity.*? ([a-zA-Z0-9_.]+)/").find(out)
        return match?.groupValues?.get(1) ?: ""
    }
}
