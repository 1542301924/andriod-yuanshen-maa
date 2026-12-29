package com.maa.genshin.core

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/** 动作接口。坐标统一使用参考分辨率下的像素，执行前换算到设备分辨率。 */
interface Action {
    fun run(): Boolean
}

/** 动作工厂。 */
object Actions {

    fun build(node: PipelineNode, resource: Resource, ctx: TaskContext): Action? {
        val params = node.actionParams
        return when (node.actionType) {
            "DoNothing" -> DoNothingAction()
            "Click" -> ClickAction(params, resource, ctx)
            "LongPress" -> LongPressAction(params, resource, ctx)
            "Swipe" -> SwipeAction(params, resource, ctx)
            "Scroll" -> ScrollAction(params, resource, ctx)
            "StartApp" -> StartAppAction(params, ctx)
            "StopApp" -> StopAppAction(params, ctx)
            "StopTask" -> StopTaskAction(ctx)
            "Custom" -> CustomAction(params, ctx)
            else -> {
                Log.w("Actions", "未知的动作类型：${node.actionType}")
                null
            }
        }
    }

    /** 解析 target / begin / end 参数。 */
    fun resolveTarget(value: Any?, ctx: TaskContext, resource: Resource, currentNode: String): Box? {
        val raw = value ?: JSONObject.NULL
        if (raw === JSONObject.NULL) {
            return ctx.lastHit(currentNode)?.box
        }
        return when (raw) {
            is Boolean -> if (raw) ctx.lastHit(currentNode)?.box else null
            is String -> {
                if (raw.startsWith("@")) resource.layoutBox(raw.substring(1))
                else ctx.lastHit(raw)?.box
            }
            is JSONArray -> {
                if (raw.length() == 2) {
                    Box(raw.getInt(0), raw.getInt(1), 1, 1)
                } else if (raw.length() >= 4) {
                    Box(raw.getInt(0), raw.getInt(1), raw.getInt(2), raw.getInt(3))
                } else {
                    null
                }
            }
            else -> null
        }
    }
}

/** 什么都不做。 */
class DoNothingAction : Action {
    override fun run(): Boolean = true
}

/** 点击。 */
class ClickAction(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Action {

    override fun run(): Boolean {
        val node = ctx.currentNode
        var box = Actions.resolveTarget(params.opt("target"), ctx, resource, node) ?: return false
        val offset = params.optJSONArray("target_offset")
        if (offset != null && offset.length() >= 2) {
            box = Box(box.x + offset.getInt(0), box.y + offset.getInt(1), box.w, box.h)
        }
        val (dx, dy) = ctx.toDevice(box.centerX, box.centerY)
        ctx.logger("点击 ($dx, $dy)")
        return ctx.controller?.click(dx, dy) ?: false
    }
}

/** 长按。 */
class LongPressAction(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Action {

    override fun run(): Boolean {
        val node = ctx.currentNode
        val box = Actions.resolveTarget(params.opt("target"), ctx, resource, node) ?: return false
        val duration = params.optInt("duration", 1000)
        val (dx, dy) = ctx.toDevice(box.centerX, box.centerY)
        ctx.logger("长按 ($dx, $dy) ${duration}ms")
        return ctx.controller?.longPress(dx, dy, duration) ?: false
    }
}

/** 滑动。 */
class SwipeAction(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Action {

    override fun run(): Boolean {
        val node = ctx.currentNode
        val begin = Actions.resolveTarget(params.opt("begin"), ctx, resource, node) ?: return false
        val end = Actions.resolveTarget(params.opt("end"), ctx, resource, node) ?: return false
        val duration = params.optInt("duration", 300)
        val (x1, y1) = ctx.toDevice(begin.centerX, begin.centerY)
        val (x2, y2) = ctx.toDevice(end.centerX, end.centerY)
        ctx.logger("滑动 ($x1, $y1) -> ($x2, $y2)")
        return ctx.controller?.swipe(x1, y1, x2, y2, duration) ?: false
    }
}

/** 滚动（在指定位置滑动一段距离）。 */
class ScrollAction(
    private val params: JSONObject,
    private val resource: Resource,
    private val ctx: TaskContext,
) : Action {

    override fun run(): Boolean {
        val node = ctx.currentNode
        val box = Actions.resolveTarget(params.opt("target"), ctx, resource, node) ?: return false
        val dx = params.optInt("dx", 0)
        val dy = params.optInt("dy", -400)
        val duration = params.optInt("duration", 500)
        val (x, y) = ctx.toDevice(box.centerX, box.centerY)
        ctx.logger("滚动 ($x, $y) dy=$dy")
        return ctx.controller?.swipe(x, y, x + dx, y + dy, duration) ?: false
    }
}

/** 启动应用。 */
class StartAppAction(
    private val params: JSONObject,
    private val ctx: TaskContext,
) : Action {
    override fun run(): Boolean {
        val pkg = params.optString("package").ifEmpty { "com.miHoYo.Yuanshen" }
        ctx.logger("启动应用 $pkg")
        return ctx.controller?.startApp(pkg) ?: false
    }
}

/** 停止应用。 */
class StopAppAction(
    private val params: JSONObject,
    private val ctx: TaskContext,
) : Action {
    override fun run(): Boolean {
        val pkg = params.optString("package").ifEmpty { "com.miHoYo.Yuanshen" }
        return ctx.controller?.stopApp(pkg) ?: false
    }
}

/** 终止任务。 */
class StopTaskAction(private val ctx: TaskContext) : Action {
    override fun run(): Boolean {
        ctx.logger("任务被节点终止")
        ctx.stopRequested = true
        return true
    }
}

/** 自定义动作（由各日常任务注册）。 */
class CustomAction(
    private val params: JSONObject,
    private val ctx: TaskContext,
) : Action {
    override fun run(): Boolean {
        val name = params.optString("name", "")
        val callback = CustomRegistry.actions[name] ?: run {
            Log.w("CustomAction", "未注册的自定义动作：$name")
            return false
        }
        return try {
            callback(ctx, params)
        } catch (t: Throwable) {
            Log.e("CustomAction", "自定义动作 $name 异常", t)
            false
        }
    }
}

/** 参考分辨率 → 设备分辨率。 */
fun TaskContext.toDevice(x: Int, y: Int): Pair<Int, Int> =
    Math.round(x * scaleX) to Math.round(y * scaleY)
