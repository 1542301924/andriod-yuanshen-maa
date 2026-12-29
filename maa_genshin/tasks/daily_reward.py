"""每日奖励（签到）：活动一览 → 每日奖励 → 领取。"""

from __future__ import annotations

from ..core.context import TaskContext
from ..core.logger import logger
from . import menus
from .base import TaskHelper


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    logger.info("开始领取每日奖励")

    helper.close_popups()
    if not menus.open_paimon_menu(helper):
        return False
    if not helper.click_template(menus.MENU_EVENT, timeout=6, required=False):
        logger.error("派蒙菜单里找不到活动入口")
        return False
    helper.sleep(2.0)

    # 活动一览里切到「签到 / 每日奖励」页签
    if helper.click_template("tab_sign_in", timeout=4, required=False):
        helper.sleep(1.2)
    elif helper.click_template("btn_daily_reward", timeout=4, required=False):
        helper.sleep(1.2)

    claimed = False
    for _ in range(5):
        if helper.stop_requested():
            break
        if helper.click_template("btn_sign_reward", timeout=3, required=False):
            claimed = True
            helper.sleep(1.0)
            helper.click_template("btn_confirm", timeout=2, required=False)
            helper.sleep(0.8)
        else:
            break

    # 一并把活动一览里的可领取奖励领掉
    helper.click_template("btn_claim_all", timeout=3, required=False)
    helper.sleep(0.8)

    logger.info("每日奖励处理完毕" + ("，已领取" if claimed else "，没有可领取项"))
    return True
