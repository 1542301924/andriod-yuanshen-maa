package com.maa.genshin.tasks

import com.maa.genshin.core.Box
import com.maa.genshin.core.toDevice
import kotlin.math.roundToInt

/**
 * 战斗自动化：普通攻击 + 元素战技 + 元素爆发 + 切人。
 *
 * 秘境/地脉这类有「自动战斗」开关的界面会走游戏内自动，
 * 这里的轮转主要用于大世界委托里的击杀类委托。
 */
object Combat {

    /** 按住某个比例位置（长按）。 */
    private fun hold(h: TaskHelper, ratioX: Double, ratioY: Double, durationMs: Int) {
        val image = h.screenshot() ?: return
        val x = (ratioX * image.cols()).roundToInt()
        val y = (ratioY * image.rows()).roundToInt()
        val (dx, dy) = h.ctx.toDevice(x, y)
        h.controller.swipe(dx, dy, dx, dy, durationMs)
    }

    /** 轻点某个比例位置。 */
    private fun tap(h: TaskHelper, ratioX: Double, ratioY: Double) {
        val image = h.screenshot() ?: return
        val x = (ratioX * image.cols()).roundToInt()
        val y = (ratioY * image.rows()).roundToInt()
        val (dx, dy) = h.ctx.toDevice(x, y)
        h.controller.click(dx, dy)
    }

    /** 取布局表里的比例点，没有则用兜底比例。 */
    private fun ratioOf(h: TaskHelper, name: String, fallbackX: Double, fallbackY: Double): Pair<Double, Double> {
        val box: Box? = h.resource.layoutBox(name)
        if (box == null) return fallbackX to fallbackY
        val image = h.screenshot() ?: return fallbackX to fallbackY
        return box.centerX.toDouble() / image.cols() to box.centerY.toDouble() / image.rows()
    }

    /** 跳过对话 / 动画。 */
    fun skipDialogue(h: TaskHelper, rounds: Int = 6): Int {
        var count = 0
        for (i in 0 until rounds) {
            if (h.clickTemplate("btn_skip", timeoutMs = 0, required = false)) {
                count++
                h.sleep(500)
            } else if (h.clickTemplate("btn_dialogue_next", timeoutMs = 0, required = false)) {
                count++
                h.sleep(400)
            } else {
                break
            }
        }
        return count
    }

    /**
     * 自动战斗，直到出现结束标志或超时。
     *
     * 轮转策略：普攻 → 战技 → 爆发（可用时）→ 定期切人。
     */
    fun autoBattle(
        h: TaskHelper,
        timeoutMs: Long = 300_000,
        doneTemplates: List<String> = listOf("combat_settle", "commission_done", "battle_reward"),
    ): Boolean {
        val attack = ratioOf(h, "btn_attack", 0.93, 0.79)
        val skill = ratioOf(h, "btn_skill", 0.862, 0.706)
        val burst = ratioOf(h, "btn_burst", 0.928, 0.612)

        val deadline = System.currentTimeMillis() + timeoutMs
        var lastBurst = 0L
        var lastSwitch = 0L
        h.ctx.logger("进入自动战斗")

        while (System.currentTimeMillis() < deadline) {
            if (h.ctx.stopRequested) return false

            for (name in doneTemplates) {
                if (h.exists(name)) {
                    h.ctx.logger("检测到结束标志：$name")
                    return true
                }
            }

            val now = System.currentTimeMillis()
            if (now - lastBurst > 6000) {
                lastBurst = now
                if (h.exists("burst_ready")) {
                    tap(h, burst.first, burst.second)
                    h.sleep(200)
                }
            }
            if (now - lastSwitch > 9000) {
                lastSwitch = now
                if (h.exists("char_switch_ready")) {
                    h.clickTemplate("char_switch_ready", timeoutMs = 0, required = false)
                    h.sleep(300)
                }
            }

            tap(h, skill.first, skill.second)
            h.sleep(150)
            hold(h, attack.first, attack.second, 900)
            skipDialogue(h, 1)
        }

        h.ctx.logger("自动战斗超时")
        return false
    }

    /** 等待战斗结束。 */
    fun waitBattleEnd(h: TaskHelper, timeoutMs: Long = 600_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (h.ctx.stopRequested) return false
            if (h.exists("combat_settle")) return true
            h.sleep(1000)
        }
        return false
    }

    /** 领取结算奖励。 */
    fun claimRewards(h: TaskHelper, rounds: Int = 5): Boolean {
        var claimed = false
        for (i in 0 until rounds) {
            val hit = h.clickTemplate("btn_reward_confirm", timeoutMs = 0, required = false) ||
                h.clickTemplate("btn_domain_settle", timeoutMs = 0, required = false) ||
                h.clickTemplate("btn_claim_all", timeoutMs = 0, required = false)
            if (!hit) break
            claimed = true
            h.sleep(800)
        }
        return claimed
    }
}
