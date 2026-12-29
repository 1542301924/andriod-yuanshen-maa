"""模板清单：程序需要哪些找图素材，以及它们分别出现在哪个界面。

网页面板的「采集模板」页会按这份清单给用户提示，
采集到的图片存放在 ``resources/image/`` 目录下。
"""

from __future__ import annotations

from typing import Dict, List

# name -> (所属界面, 说明)
TEMPLATES: Dict[str, tuple] = {
    # -- 通用 ---------------------------------------------------------------
    "btn_close": ("通用", "弹窗右上角关闭按钮"),
    "btn_back": ("通用", "界面左上角返回箭头"),
    "btn_confirm": ("通用", "确认按钮"),
    "btn_cancel": ("通用", "取消按钮"),
    "btn_claim_all": ("通用", "一键领取按钮"),
    "btn_claim_reward": ("通用", "奖励领取按钮"),
    "btn_skip": ("通用", "跳过对话 / 动画按钮"),
    "btn_dialogue_next": ("通用", "对话继续按钮"),
    "popup_confirm": ("通用", "确认弹窗中的确定按钮"),
    "popup_notice": ("通用", "公告 / 提示弹窗"),
    # -- 派蒙菜单 -----------------------------------------------------------
    "paimon_menu": ("派蒙菜单", "左上角派蒙头像（打开菜单）"),
    "menu_handbook": ("派蒙菜单", "冒险之证入口"),
    "menu_quest": ("派蒙菜单", "任务入口"),
    "menu_bag": ("派菜单", "背包入口"),
    "menu_character": ("派蒙菜单", "角色入口"),
    "menu_event": ("派蒙菜单", "活动一览入口"),
    "menu_map": ("派蒙菜单", "地图入口"),
    "menu_wish": ("派蒙菜单", "祈愿入口"),
    "menu_battle_pass": ("派蒙菜单", "纪行入口"),
    # -- 冒险之证 -----------------------------------------------------------
    "handbook_tab_overview": ("冒险之证", "见闻页签"),
    "handbook_tab_commission": ("冒险之证", "委托页签"),
    "handbook_tab_domain": ("冒险之证", "秘境页签"),
    "handbook_tab_bounty": ("冒险之证", "讨伐页签"),
    # -- 顶栏 ---------------------------------------------------------------
    "resin_icon": ("顶栏", "原粹树脂图标"),
    "resin_full": ("顶栏", "树脂 1600/1600 文字"),
    "mora_icon": ("顶栏", "摩拉图标"),
    "team_char_1": ("顶栏", "左上角第一位角色头像"),
    "char_switch_ready": ("顶栏", "可切换角色的角色头像"),
    "burst_ready": ("顶栏", "元素爆发可用标记"),
    # -- 右侧功能栏 ---------------------------------------------------------
    "btn_map": ("右侧功能栏", "地图按钮"),
    "btn_character": ("右侧功能栏", "角色按钮"),
    "btn_bag": ("右侧功能栏", "背包按钮"),
    "btn_quest": ("右侧功能栏", "任务按钮"),
    "btn_event": ("右侧功能栏", "活动按钮"),
    "btn_shop": ("右侧功能栏", "商城按钮"),
    # -- 任务菜单 -----------------------------------------------------------
    "tab_quest_commission": ("任务界面", "委托页签"),
    "btn_quest_accept": ("任务界面", "接取委托按钮"),
    "btn_quest_go": ("任务界面", "前往按钮"),
    "commission_done": ("任务界面", "委托完成提示"),
    # -- 冒险家协会-委托 ----------------------------------------------------
    "commission_row_1": ("冒险家协会-委托", "第一条每日委托条目"),
    "commission_row_2": ("冒险家协会-委托", "第二条每日委托条目"),
    "commission_row_3": ("冒险家协会-委托", "第三条每日委托条目"),
    "commission_row_4": ("冒险家协会-委托", "第四条每日委托条目"),
    "btn_commission_go": ("冒险家协会-委托", "委托条目右侧的「前进」按钮"),
    "btn_commission_finish": ("冒险家协会-委托", "已完成委托的「领取」按钮"),
    "btn_commission_dispatch": ("冒险家协会-委托", "未开始委托的「派遣」按钮"),
    "btn_commission_start": ("冒险家协会-委托", "开始委托按钮"),
    "btn_commission_select_char": ("冒险家协会-委托", "选择角色按钮"),
    "btn_commission_confirm": ("冒险家协会-委托", "确认委托按钮"),
    "btn_reward_confirm": ("奖励结算", "确认奖励弹窗按钮"),
    # -- 每日奖励 / 签到 ---------------------------------------------------
    "btn_daily_reward": ("活动界面", "每日奖励入口"),
    "tab_sign_in": ("活动界面", "签到页签"),
    "btn_sign_in": ("每日奖励", "签到按钮"),
    "btn_sign_reward": ("每日奖励", "领取签到奖励"),
    # -- 地脉花 -------------------------------------------------------------
    "btn_leyline": ("地图界面", "地脉锚点按钮"),
    "leyline_row_1": ("地图-地脉", "第一个地脉"),
    "leyline_row_2": ("地图-地脉", "第二个地脉"),
    "btn_leyline_challenge": ("地图-地脉", "挑战按钮"),
    "btn_leyline_dispatch": ("地图-地脉", "派遣按钮"),
    # -- 秘境 ---------------------------------------------------------------
    "btn_domain": ("秘境界面", "秘境入口"),
    "tab_domain_blessing": ("秘境-花之邀约", "花之邀约页签"),
    "tab_domain_weapon": ("秘境-武器", "武器页签"),
    "tab_domain_artifact": ("秘境-圣遗物", "圣遗物页签"),
    "domain_row_1": ("秘境-选择", "第一个可挑战秘境"),
    "domain_row_2": ("秘境-选择", "第二个可挑战秘境"),
    "btn_domain_challenge": ("秘境-选择", "挑战按钮"),
    "btn_team_setup": ("秘境-选择", "编队按钮"),
    "btn_team_auto_battle": ("编队界面", "自动战斗开关"),
    "btn_team_confirm": ("编队界面", "出发按钮"),
    "btn_battle_start": ("战斗界面", "开始战斗按钮"),
    "btn_battle_skip": ("战斗界面", "跳过动画按钮"),
    "btn_domain_settle": ("战斗结算", "结算奖励按钮"),
    "combat_settle": ("战斗结算", "战斗结束标志"),
    # -- 派遣探索 -----------------------------------------------------------
    "btn_expedition": ("冒险家协会-派遣", "派遣探索入口"),
    "expedition_row_1": ("冒险家协会-派遣", "第一条派遣"),
    "expedition_row_2": ("冒险家协会-派遣", "第二条派遣"),
    "btn_expedition_dispatch": ("冒险家协会-派遣", "立即派遣按钮"),
    "btn_expedition_collect": ("冒险家协会-派遣", "领取派遣奖励"),
    # -- 背包 / 合成 --------------------------------------------------------
    "btn_bag_filter": ("背包", "筛选按钮"),
    "btn_crafting_table": ("背包", "合成台入口"),
    "tab_crafting": ("合成台", "合成页签"),
    "btn_crafting_confirm": ("合成台", "合成按钮"),
    "btn_crafting_material": ("合成台", "材料选择"),
    # -- 纪行 / 活跃度 ------------------------------------------------------
    "btn_battle_pass": ("活动界面", "纪行按钮"),
    "btn_activity_points": ("活动界面", "活动积分 / 活跃度入口"),
}


def checklist() -> List[Dict[str, str]]:
    """返回采集清单。"""
    return [
        {"name": name, "scene": scene, "desc": desc}
        for name, (scene, desc) in TEMPLATES.items()
    ]
