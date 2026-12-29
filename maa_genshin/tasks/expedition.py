"""探索派遣：在冒险之证/冒险家协会派遣角色并领取收益。"""

from __future__ import annotations

from ..core.context import TaskContext
from ..core.logger import logger
from . import menus
from .base import TaskHelper

EXPEDITION_ROWS = ("expedition_row_1", "expedition_row_2", "expedition_row_3", "expedition_row_4")


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    logger.info("开始执行探索派遣")

    helper.close_popups()
    opened = False
    if menus.open_handbook(helper):
        if menus.switch_handbook_tab(helper, menus.HANDBOOK_TAB_COMMISSION):
            opened = helper.exists("btn_expedition_dispatch") or helper.exists("expedition_row_1")
    if not opened:
        logger.warning("冒险之证里没有派遣入口，尝试冒险家协会")
        if helper.click_template("btn_expedition", timeout=5, required=False):
            helper.sleep(1.5)
            opened = True
    if not opened:
        logger.error("找不到探索派遣入口")
        return False

    dispatched = 0
    for row in EXPEDITION_ROWS:
        if helper.stop_requested():
            break
        if helper.click_template("btn_expedition_collect", timeout=2, required=False):
            logger.info("领取派遣收益")
            helper.sleep(1.0)
            continue
        helper.click_template(row, timeout=2, required=False)
        helper.sleep(0.8)
        if helper.click_template("btn_expedition_dispatch", timeout=3, required=False):
            logger.info(f"已派遣：{row}")
            dispatched += 1
            helper.sleep(1.2)
            helper.click_template("btn_confirm", timeout=2, required=False)
            helper.sleep(0.8)

    logger.info(f"探索派遣完成，新派遣 {dispatched} 条")
    return True
