"""地脉花：大地图 → 地脉 → 挑战 → 自动战斗 → 领取。"""

from __future__ import annotations

from ..core.context import TaskContext
from ..core.logger import logger
from . import combat, menus
from .base import TaskHelper


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    battle_timeout = float(ctx.data.get("leyline_battle_timeout", 120))
    logger.info("开始执行地脉花")

    helper.close_popups()
    if not menus.open_map(helper):
        logger.error("无法打开大地图")
        return False

    if not helper.click_template("btn_leyline", timeout=6, required=False):
        logger.error("大地图里找不到地脉按钮")
        return False
    helper.sleep(1.5)

    claimed = 0
    for row in ("leyline_row_1", "leyline_row_2", "leyline_row_3"):
        if helper.stop_requested():
            break
        helper.click_template(row, timeout=3, required=False)
        helper.sleep(0.8)
        if helper.click_template("btn_leyline_dispatch", timeout=3, required=False):
            logger.info("地脉已派遣")
            helper.sleep(1.0)
            claimed += 1
            continue
        if helper.click_template("btn_leyline_challenge", timeout=4, required=False):
            helper.sleep(1.5)
            # 自动战斗开关
            helper.click_template("btn_team_auto_battle", timeout=2, required=False)
            helper.sleep(0.6)
            helper.click_template("btn_team_confirm", timeout=3, required=False)
            helper.sleep(1.5)
            combat.auto_battle(
                helper,
                timeout=battle_timeout,
                done_templates=("combat_settle", "battle_reward"),
            )
            combat.claim_rewards(helper)
            claimed += 1
            # 回到大地图
            helper.back(1)
            helper.sleep(1.2)

    logger.info(f"地脉花处理完毕，共 {claimed} 处")
    return claimed > 0
