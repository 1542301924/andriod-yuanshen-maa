package com.maa.genshin.core

import android.util.Log
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * 流水线调度器。
 *
 * 执行语义与 MaaFramework 的 PipelineTask 完全一致：
 * - 入口节点本身是第一个候选，被识别命中后执行其动作；
 * - 随后扫描该节点的 `next` 列表，按顺序识别，命中第一个即执行其动作；
 * - `next` 全部未命中且超时 → 转入当前节点的 `on_error`；
 * - 动作执行失败 → 转入该节点的 `on_error`；
 * - 支持 `jump_back` 回跳栈与 `[Anchor]` 引用。
 */
class Tasker(
    val resource: Resource,
    val controller: Controller,
    val ctx: TaskContext = TaskContext(),
) {

    companion object {
        private const val TAG = "Tasker"

        const val IDLE = "idle"
        const val RUNNING = "running"
        const val SUCCESS = "success"
        const val FAILED = "failed"
        const val STOPPED = "stopped"
    }

    var status: String = IDLE
        private set

    var currentTask: String? = null
        private set

    /** 当前节点名（界面显示用）。 */
    var currentNode: String = ""
        private set

    private val queue = ArrayDeque<String>()
    private var screenshot: Mat? = null
    private var screenshotTime = 0L

    init {
        ctx.controller = controller
        ctx.stopRequested = false
        ctx.screenshotProvider = { refreshScreenshot() }
    }

    // -- 对外接口 -----------------------------------------------------------

    fun postTask(entry: String): Boolean {
        if (!resource.pipeline.contains(entry)) {
            Log.e(TAG, "入口节点不存在：$entry")
            return false
        }
        queue.addLast(entry)
        return true
    }

    fun requestStop() {
        ctx.stopRequested = true
    }

    fun setData(key: String, value: Any?) {
        ctx.data[key] = value
    }

    fun run(): String {
        status = RUNNING
        var last = SUCCESS
        while (queue.isNotEmpty()) {
            if (ctx.stopRequested) break
            val entry = queue.removeFirst()
            currentTask = entry
            ctx.logger("▶ 开始任务：$entry")
            last = runPipeline(entry)
            ctx.logger(if (last == SUCCESS) "✔ 任务完成：$entry" else "✖ 任务结束（$last）：$entry")
        }
        currentTask = null
        status = when {
            ctx.stopRequested -> STOPPED
            last == SUCCESS -> SUCCESS
            else -> FAILED
        }
        return status
    }

    // -- 流水线 -------------------------------------------------------------

    private fun runPipeline(entry: String): String {
        var node = entry
        var candidates = listOf(NodeAttr(entry, false))
        var errorHandling = false
        val jumpbackStack = ArrayDeque<String>()
        var guard = 0

        while (candidates.isNotEmpty()) {
            guard++
            if (guard > 20_000) {
                Log.e(TAG, "流水线步数过多，疑似死循环")
                return FAILED
            }
            if (ctx.stopRequested) return STOPPED

            val detail = runNext(candidates, node)

            if (detail == null) {
                // 一个候选都没命中
                if (errorHandling) {
                    Log.e(TAG, "错误处理失败（节点 $node）")
                    return FAILED
                }
                ctx.logger("节点 $node 等待超时，转入 on_error")
                errorHandling = true
                candidates = resolveCandidates(node, "on_error")
                continue
            }

            val (hitName, completed, jumpBack) = detail
            errorHandling = false
            val preNodeName = node
            node = hitName

            if (jumpBack) jumpbackStack.addLast(preNodeName)

            if (completed) {
                candidates = resolveCandidates(node, "next")
            } else {
                ctx.logger("节点 $node 动作执行失败，转入 on_error")
                errorHandling = true
                candidates = resolveCandidates(node, "on_error")
            }

            if (candidates.isEmpty() && !errorHandling && jumpbackStack.isNotEmpty()) {
                node = jumpbackStack.removeLast()
                candidates = resolveCandidates(node, "next")
            }
        }

        return if (errorHandling) FAILED else SUCCESS
    }

    private fun resolveCandidates(nodeName: String, key: String): List<NodeAttr> {
        val node = resource.pipeline[nodeName] ?: return emptyList()
        val resolved = mutableListOf<NodeAttr>()
        for (attr in node.resolveList(key)) {
            var name = attr.node
            if (name.startsWith("[Anchor]")) {
                val anchor = ctx.anchors[name.substring("[Anchor]".length)]
                if (anchor == null) continue
                name = anchor
            }
            val target = resource.pipeline[name] ?: continue
            if (!target.enabled) continue
            if (ctx.count(name) >= target.maxHit) continue
            resolved += NodeAttr(name, attr.jumpBack)
        }
        return resolved
    }

    /**
     * 顺序识别候选列表，命中第一个就执行它的动作。
     * 返回 (命中节点名, 动作是否成功, 是否回跳)；全部未命中返回 null。
     */
    private fun runNext(candidates: List<NodeAttr>, pretaskName: String): Triple<String, Boolean, Boolean>? {
        val pretask = resource.pipeline[pretaskName]
        val timeout = pretask?.timeout ?: 20_000
        val rateLimit = pretask?.rateLimit ?: 500
        val deadline = System.currentTimeMillis() + timeout

        while (true) {
            val image = refreshScreenshot()
            if (image == null) {
                Thread.sleep(300)
                continue
            }
            for (attr in candidates) {
                val name = attr.node
                val target = resource.pipeline[name] ?: continue
                ctx.currentNode = name
                val recognizer = Recognitions.build(target, resource, ctx) ?: continue
                var hits = try {
                    recognizer.run(image)
                } catch (t: Throwable) {
                    Log.e(TAG, "节点 $name 识别异常", t)
                    emptyList()
                }

                if (target.inverse) {
                    if (hits.isNotEmpty()) continue
                    hits = listOf(HitResult(Box(0, 0, image.cols(), image.rows()), 1f, "inverse"))
                }
                if (hits.isEmpty()) continue

                ctx.bump(name)
                ctx.setHits(name, hits)
                val completed = runAction(target)
                return Triple(name, completed, attr.jumpBack)
            }

            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(rateLimit.coerceIn(0, 1000).toLong())
        }
    }

    private fun runAction(node: PipelineNode): Boolean {
        ctx.currentNode = node.name
        if (node.preWaitFreezes > 0) waitFreezes(node.preWaitFreezes)
        if (node.preDelay > 0) Thread.sleep(node.preDelay.toLong())

        var ok = true
        val repeat = node.repeat.coerceAtLeast(1)
        for (i in 0 until repeat) {
            if (ctx.stopRequested) return false
            val action = Actions.build(node, resource, ctx) ?: return false
            ok = try {
                action.run()
            } catch (t: Throwable) {
                Log.e(TAG, "节点 ${node.name} 动作异常", t)
                false
            }
            if (i + 1 < repeat) {
                if (node.repeatDelay > 0) Thread.sleep(node.repeatDelay.toLong())
            }
        }

        if (node.postWaitFreezes > 0) waitFreezes(node.postWaitFreezes)
        if (node.postDelay > 0) Thread.sleep(node.postDelay.toLong())
        return ok
    }

    // -- 截图 ---------------------------------------------------------------

    /** 抓取屏幕并对齐到参考分辨率。 */
    fun refreshScreenshot(): Mat? {
        val now = System.currentTimeMillis()
        if (screenshot != null && now - screenshotTime < 300) return screenshot
        val raw = controller.screencap() ?: return null
        val (refW, refH) = resource.referenceResolution
        // 设备实际像素与参考分辨率的比例：识别在参考坐标系里做，点击要换算回设备坐标
        ctx.scaleX = raw.cols().toFloat() / refW
        ctx.scaleY = raw.rows().toFloat() / refH
        val scaled: Mat = if (raw.cols() == refW && raw.rows() == refH) {
            raw
        } else {
            val resized = Mat()
            Imgproc.resize(raw, resized, org.opencv.core.Size(refW.toDouble(), refH.toDouble()))
            raw.release()
            resized
        }
        screenshot = scaled
        screenshotTime = now
        return scaled
    }

    /** 等待画面静止。 */
    private fun waitFreezes(durationMs: Int) {
        val deadline = System.currentTimeMillis() + durationMs
        var previous = refreshScreenshot()
        var stableSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(150)
            val current = refreshScreenshot()
            if (current == null || previous == null) return
            val diff = meanAbsDiff(current, previous)
            if (diff < 1.5) {
                if (System.currentTimeMillis() - stableSince >= 250) return
            } else {
                stableSince = System.currentTimeMillis()
            }
            previous = current
        }
    }

    /** 两帧的平均绝对差。 */
    private fun meanAbsDiff(a: Mat, b: Mat): Double {
        return try {
            val diff = Mat()
            Core.absdiff(a, b, diff)
            val sum = Core.sumElems(diff).`val`[0]
            val total = diff.total().toDouble() * diff.channels().toDouble()
            diff.release()
            if (total <= 0) 0.0 else sum / total
        } catch (t: Throwable) {
            0.0
        }
    }
}
