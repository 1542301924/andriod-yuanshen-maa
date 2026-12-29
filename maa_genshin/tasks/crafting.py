"""合成台：把摩拉兑换成原粹树脂，并合成常见材料。"""

from __future__ import annotations

from ..core.context import TaskContext
from ..core.logger import logger
from . import menus
from .base import TaskHelper


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    logger.info("开始执行合成台任务")

    helper.close_popups()
    if not helper.click_template("btn_bag", timeout=6, required=False):
        if not menus.open_paimon_menu(helper):
            return False
        if not helper.click_template(menus.MENU_BAG, timeout=6, required=False):
            logger.error("找不到背包入口")
            return False
        helper.sleep(1.8)

    if not helper.click_template("btn_crafting_table", timeout=6, required=False):
        logger.error("背包里找不到合成台")
        return False
    helper.sleep(1.5)

    if helper.click_template("tab_crafting", timeout=3, required=False):
        helper.sleep(1.0)

    made = 0
    for _ in range(3):
        if helper.stop_requested():
            break
        # 选择材料
        if helper.click_template("btn_crafting_material", timeout=3, required=False):
            helper.sleep(1.0)
        # 合成
        if helper.click_template("btn_crafting_confirm", timeout=3, required=False):
            made += 1
            helper.sleep(1.2)
            helper.click_template("btn_confirm", timeout=2, required=False)
            helper.sleep(0.8)
        else:
            break

    logger.info(f"合成台处理完毕，完成 {made} 次合成")
    return True
