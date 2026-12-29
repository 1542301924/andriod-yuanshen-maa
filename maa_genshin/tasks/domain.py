"""秘境（刷原粹树脂）：冒险之证看今日开放 → 进入秘境 → 自动战斗 → 结算。"""

from __future__ import annotations

from ..core.context import TaskContext
from ..core.logger import logger
from . import combat, menus
from .base import TaskHelper

# 秘境类型：花之邀约（角色突破）、武器、天赋、圣遗物
DOMAIN_TABS = (
    "tab_domain_blessing",
    "tab_domain_weapon",
    "tab_domain_artifact",
)


def _read_resin(helper: TaskHelper) -> str:
    """读取顶栏树脂数量（OCR），识别不到就返回空串。"""
    roi = helper.resource.layout_box("resin_count")
    if roi is None:
        return ""
    texts = helper.ocr_text([roi[0], roi[1], roi[2], roi[3]])
    return texts.replace(" ", "")


def run(ctx: TaskContext) -> bool:
    helper = TaskHelper(ctx)
    battle_timeout = float(ctx.data.get("domain_battle_timeout", 600))
    max_rounds = int(ctx.data.get("domain_rounds", 4))
    logger.info("开始执行秘境刷取")

    helper.close_popups()
    resin = _read_resin(helper)
    if resin:
        logger.info(f"当前树脂：{resin}")

    # 1) 先通过冒险之证确认今日开放的秘境
    if menus.open_handbook(helper):
        menus.switch_handbook_tab(helper, menus.HANDBOOK_TAB_DOMAIN)
        helper.sleep(1.0)

    rounds = 0
    for _ in range(max_rounds):
        if helper.stop_requested():
            break

        # 2) 进入秘境选择界面
        if helper.click_template("btn_domain", timeout=4, required=False):
            helper.sleep(1.5)
        elif not helper.exists("domain_row_1"):
            logger.error("找不到秘境入口")
            break

        # 3) 选择页签与秘境
        for tab in DOMAIN_TABS:
            if helper.click_template(tab, timeout=2, required=False):
                helper.sleep(1.0)
                break
        helper.click_template("domain_row_1", timeout=3, required=False)
        helper.sleep(0.8)

        # 4) 挑战 → 编队（打开自动战斗）→ 出发
        if not helper.click_template("btn_domain_challenge", timeout=5, required=False):
            logger.warning("秘境无法挑战，可能树脂不足或今日未开放")
            break
        helper.sleep(1.5)
        if helper.exists("btn_team_setup"):
            helper.click_template("btn_team_setup", timeout=3, required=False)
            helper.sleep(1.2)
        helper.click_template("btn_team_auto_battle", timeout=3, required=False)
        helper.sleep(0.6)
        if not helper.click_template("btn_team_confirm", timeout=5, required=False):
            logger.warning("编队确认失败")
            break
        helper.sleep(2.0)

        # 5) 战斗
        combat.skip_dialogue(helper)
        if not combat.wait_battle_end(helper, timeout=30):
            combat.auto_battle(
                helper,
                timeout=battle_timeout,
                done_templates=("combat_settle", "battle_reward"),
            )
        combat.claim_rewards(helper)
        rounds += 1

        # 6) 退出秘境回到大世界
        helper.back(2)
        helper.sleep(1.5)
        helper.close_popups()

    logger.info(f"秘境刷取完成，共挑战 {rounds} 次")
    return rounds > 0
