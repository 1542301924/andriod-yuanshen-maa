"""通用菜单导航：派蒙菜单、冒险之证、任务菜单、大地图。"""

from __future__ import annotations

from typing import Optional

from ..core.logger import logger
from .base import TaskHelper

# 派蒙菜单中的入口
MENU_HAND_BOOK = "menu_handbook"          # 冒险之证
MENU_QUEST = "menu_quest"                # 任务
MENU_BAG = "menu_bag"                    # 背包
MENU_CHARACTER = "menu_character"        # 角色
MENU_EVENT = "menu_event"                # 活动一览
MENU_MAP = "menu_map"                    # 地图
MENU_WISH = "menu_wish"                  # 祈愿
MENU_BATTLE_PASS = "menu_battle_pass"    # 纪行

# 冒险之证页签
HANDBOOK_TAB_OVERVIEW = "handbook_tab_overview"   # 见闻
HANDBOOK_TAB_COMMISSION = "handbook_tab_commission"  # 委托
HANDBOOK_TAB_DOMAIN = "handbook_tab_domain"      # 秘境
HANDBOOK_TAB_BOUNTY = "handbook_tab_bounty"      # 讨伐


def open_paimon_menu(helper: TaskHelper) -> bool:
    """打开派蒙菜单。"""
    if helper.exists("menu_handbook"):
        return True
    if not helper.click_template("paimon_menu", timeout=10, required=False):
        logger.warning("未找到派蒙菜单按钮")
        return False
    helper.sleep(1.2)
    return True


def open_handbook(helper: TaskHelper) -> bool:
    """进入冒险之证界面。"""
    if helper.exists(HANDBOOK_TAB_COMMISSION):
        return True
    if not open_paimon_menu(helper):
        return False
    if not helper.click_template(MENU_HAND_BOOK, timeout=10, required=False):
        logger.error("派蒙菜单里没有找到「冒险之证」入口")
        return False
    helper.sleep(1.5)
    return helper.exists(HANDBOOK_TAB_COMMISSION) or helper.exists(HANDBOOK_TAB_OVERVIEW)


def open_quest_menu(helper: TaskHelper) -> bool:
    """进入任务菜单。"""
    if helper.exists("tab_quest_commission"):
        return True
    if not helper.click_template("btn_quest", timeout=8, required=False):
        if not open_paimon_menu(helper):
            return False
        if not helper.click_template(MENU_QUEST, timeout=8, required=False):
            logger.error("找不到任务菜单入口")
            return False
        helper.sleep(1.5)
        return True
    helper.sleep(1.5)
    return True


def open_map(helper: TaskHelper) -> bool:
    """打开大地图。"""
    if helper.exists("btn_leyline"):
        return True
    if not helper.click_template("btn_map", timeout=8, required=False):
        logger.error("找不到大地图入口")
        return False
    helper.sleep(1.8)
    return True


def switch_handbook_tab(helper: TaskHelper, tab: str) -> bool:
    """切换冒险之证的页签。"""
    if not helper.click_template(tab, timeout=6, required=False):
        logger.warning(f"冒险之证里没有找到页签 {tab}")
        return False
    helper.sleep(1.0)
    return True
