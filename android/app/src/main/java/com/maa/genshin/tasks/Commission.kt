package com.maa.genshin.tasks

import com.maa.genshin.core.TaskContext

/**
 * 每日委托：接取 → 前往 → 自动战斗 → 领取。
 *
 * 优先走「冒险之证 → 委托」页签（纯菜单操作，不用跑图寻路），
 * 找不到时退回「任务菜单 → 委托」。
 *
 * 每轮都以「当前界面上真实存在的按钮」为准，而不是硬编码行号：
 * 委托条目会随完成情况上下重排，按行号点击会点错目标。
 */
object Commission {

    /** 委托列表的判定标志（出现任意一个即认为已打开列表）。 */
    private val LIST_MARKERS = listOf(
        "commission_row_1",
        "btn_commission_go",
        "btn_commission_dispatch",
        "btn_commission_finish",
    )

    /** 打开每日委托列表。 */
    fun openCommissionList(h: TaskHelper): Boolean {
        if (Menus.openHandbook(h)) {
            if (Menus.switchHandbookTab(h, Menus.TAB_COMMISSION)) {
                if (h.existsAny(LIST_MARKERS)) return true
            }
            h.ctx.logger("冒险之证里没有委托列表，改用任务菜单")
        }
        if (Menus.openQuestMenu(h)) {
            h.clickTemplate("tab_quest_commission", timeoutMs = 4000, required = false)
            h.sleep(1000)
            if (h.existsAny(LIST_MARKERS)) return true
        }
        return false
    }

    /** 接取 / 派遣一条委托。点击「前往」后可能要选角色。 */
    private fun acceptAndDispatch(h: TaskHelper) {
        if (h.clickTemplate("btn_quest_accept", timeoutMs = 3000, required = false)) h.sleep(1200)
        if (h.clickTemplate("btn_commission_start", timeoutMs = 3000, required = false)) h.sleep(1200)
        if (h.clickTemplate("btn_commission_select_char", timeoutMs = 2500, required = false)) {
            h.sleep(1200)
            h.clickTemplate("btn_commission_confirm", timeoutMs = 2500, required = false)
            h.sleep(1200)
        }
    }

    /** 点击「前往」，等自动寻路结束后进入战斗。 */
    private fun goAndFight(h: TaskHelper, battleTimeoutMs: Long): Boolean {
        h.ctx.logger("已点击「前往」，等待自动寻路")

        val deadline = System.currentTimeMillis() + 40_000
        while (System.currentTimeMillis() < deadline) {
            if (h.ctx.stopRequested) return false
            // 寻路途中可能有对话 / 过场动画
            if (h.exists("btn_skip") || h.exists("btn_dialogue_next")) {
                Combat.skipDialogue(h)
            }
            // 战斗开始的标志
            if (h.exists("btn_battle_start")) {
                h.clickTemplate("btn_battle_start", timeoutMs = 0, required = false)
                break
            }
            h.sleep(1000)
        }

        return Combat.autoBattle(
            h,
            timeoutMs = battleTimeoutMs,
            doneTemplates = listOf("commission_done", "combat_settle", "battle_reward"),
        )
    }

    /** 处理一条委托：领取奖励 / 前往战斗。 */
    private fun handleOne(h: TaskHelper, battleTimeoutMs: Long): Boolean {
        // 已完成 → 直接领奖
        if (h.clickTemplate("btn_commission_finish", timeoutMs = 2500, required = false)) {
            h.ctx.logger("领取已完成的委托奖励")
            Combat.claimRewards(h)
            return true
        }

        // 未开始 → 先接取 / 派遣
        acceptAndDispatch(h)

        // 「前往」
        if (h.clickTemplate("btn_commission_go", timeoutMs = 4000, required = false)) {
            goAndFight(h, battleTimeoutMs)
            Combat.claimRewards(h)
            return true
        }

        // 已经在任务界面（冒险家协会「前往」按钮）
        if (h.clickTemplate("btn_quest_go", timeoutMs = 4000, required = false)) {
            goAndFight(h, battleTimeoutMs)
            Combat.claimRewards(h)
            return true
        }

        return false
    }

    fun run(ctx: TaskContext, helper: TaskHelper): Boolean {
        val battleTimeout = (ctx.data["commission_battle_timeout"] as? Long) ?: 180_000L
        ctx.logger("开始执行每日委托")

        helper.closePopups()
        if (!openCommissionList(helper)) {
            ctx.logger("无法打开每日委托列表")
            return false
        }

        var handled = 0
        // 每日 4 条委托；多跑两轮兜底（条目可能因状态变化才显露出来）
        for (round in 0 until 6) {
            if (ctx.stopRequested) break

            if (!handleOne(helper, battleTimeout)) {
                ctx.logger("委托列表里没有可处理的条目，结束")
                break
            }
            handled++

            // 回到委托列表，处理下一条
            helper.back(2)
            helper.sleep(800)
            if (!openCommissionList(helper)) {
                ctx.logger("无法回到委托列表，结束")
                break
            }
        }

        ctx.logger("每日委托处理完毕，共处理 $handled 条")
        return handled > 0
    }
}
