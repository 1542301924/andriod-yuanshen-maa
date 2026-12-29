package com.maa.genshin.core

import org.opencv.core.Mat

/** 矩形框（左上角 + 宽高）。 */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
    val centerX: Int get() = x + w / 2
    val centerY: Int get() = y + h / 2
    val right: Int get() = x + w
    val bottom: Int get() = y + h
}

/** 一次识别的命中结果。 */
data class HitResult(
    val box: Box,
    val score: Float,
    val detail: String,
)

/** 设备控制器抽象。 */
interface Controller {
    /** 截图，返回 BGR 三通道。 */
    fun screencap(): Mat?

    /** 点击设备坐标。 */
    fun click(x: Int, y: Int): Boolean

    /** 滑动。 */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean

    /** 长按。 */
    fun longPress(x: Int, y: Int, durationMs: Int): Boolean

    /** 启动应用。 */
    fun startApp(pkg: String): Boolean

    /** 停止应用。 */
    fun stopApp(pkg: String): Boolean

    /** 执行 shell 命令，返回标准输出。 */
    fun shell(command: String): String

    /** 设备分辨率。 */
    fun screenSize(): Pair<Int, Int>
}
