"""每日委托：接取 → 前往 → 自动战斗 → 领取。"""

from __future__ import annotations

import time
from typing import Optional

from ..core.context import TaskContext
from ..core.logger import logger
from . import combat, menus
from .base import TaskHelper

COMMISSION_COUNT = 4


def _open_commission_list(helper: TaskHelper) -> bool:
    """打开每日委托列表。优先冒险之证，其次任务菜单。"""
    if menus.open_handbook(helper):
        if menus.switch_handbook_tab(helper, menus.HANDBOOK_TAB_COMMISSION):
            if helper.exists("commission_row_1") or helper.exists("btn_commission_dispatch"):
                return True
        logger.info("冒险之证里没有委托列表，改用任务菜单")
    if menus.open_quest_menu(helper):
        helper.click_template("tab_quest_commission", timeout=4, required=False)
        helper.sleep(1.0)
        return helper.exists("commission_row_1") or helper.exists("btn_commission_dispatch")
    return False


def _accept_and_dispatch(helper: TaskHelper) -> bool:
    """接取一条新委托并开始前往。"""
    if helper.click_template("btn_quest_accept", timeout=3, required=False):
        helper.sleep(1.2)
    if helper.click_template("btn_commission_start", timeout=3, required=False):
        helper.sleep(1.2)
    if helper.click_template("btn_commission_dispatch", timeout=3, required=False):
        helper.sleep(1.0)
    # 选择角色
    if helper.exists("btn_commission_select_char"):
        helper.click_template("btn_commission_select_char", timeout=2, required=False)
        helper.sleep(1.0)
    if helper.click_template("btn_commission_confirm", timeout=3, required=False):
        helper.sleep(1.2)
    return True


def _go_and_fight(helper: TaskHelper, timeout: float) -> bool:
    """点击前往，等待寻路结束后自动战斗。"""
    if helper.click_template("btn_quest_go", timeout=4, required=False):
        logger.info("已点击「前往」，等待自动寻路")
    # 寻路期间可能弹出对话
    deadline = time.time() + 40
    while time.time() < deadline:
        if helper.exists("btn_skip") or helper.exists("btn_dialogue_next"):
            combat.skip_dialogue(helper)
        if helper.exists("commission_done") or helper.exists("combat_settle"):
            break
        if helper.exists("btn_quest_go") is False and helper.exists("btn_claim_reward"):
            break
        helper.sleep(1.0)
    return combat.auto_battle(
        helper,
        timeout=timeout,
        done_templates=("commission_done", "combat_settle", "battle_reward"),
    )


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    battle_timeout = float(ctx.data.get("commission_battle_timeout", 180))
    logger.info("开始执行每日委托")

    helper.close_popups()
    if not _open_commission_list(helper):
        logger.error("无法打开每日委托列表")
        return False

    finished = 0
    for index in range(COMMISSION_COUNT):
        if helper.stop_requested():
            break

        # 1) 已完成 → 直接领取
        if helper.click_template("btn_commission_finish", timeout=3, required=False):
            logger.info("领取已完成的委托奖励")
            combat.claim_rewards(helper)
            finished += 1
            continue

        # 2) 未开始 → 接取并前往
        row = f"commission_row_{index + 1}"
        if not helper.exists(row):
            row = "commission_row_1"
        helper.click_template(row, timeout=3, required=False)
        helper.sleep(0.8)
        _accept_and_dispatch(helper)
        _go_and_fight(helper, battle_timeout)
        combat.claim_rewards(helper)
        finished += 1

    logger.info(f"每日委托处理完毕，共处理 {finished} 条")
    return finished > 0
