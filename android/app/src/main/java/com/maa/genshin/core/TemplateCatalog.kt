package com.maa.genshin.core

/**
 * 找图素材清单。
 *
 * 每项：名字 → (所属界面, 说明, 是否为每日委托必需)。
 * `essential` 标出的是每日委托链路必需的一批，采集时优先补这些，
 * 其余日常（地脉花、秘境、派遣等）后续再补。
 */
object TemplateCatalog {

    /** 一个模板条目。 */
    data class Entry(
        val name: String,
        val screen: String,
        val desc: String,
        val essential: Boolean = false,
    )

    /** 清单原始项：所属界面、说明、是否必需。 */
    private data class Raw(
        val screen: String,
        val desc: String,
        val essential: Boolean = false,
    )

    private fun raw(screen: String, desc: String, essential: Boolean = false) = Raw(screen, desc, essential)

    private val table = linkedMapOf(
        // 通用
        "btn_close" to raw("通用", "弹窗右上角关闭按钮"),
        "btn_back" to raw("通用", "界面左上角返回箭头"),
        "btn_confirm" to raw("通用", "确认按钮"),
        "btn_cancel" to raw("通用", "取消按钮"),
        "btn_claim_all" to raw("通用", "一键领取按钮", true),
        "btn_claim_reward" to raw("通用", "奖励领取按钮"),
        "btn_skip" to raw("通用", "跳过对话 / 动画按钮", true),
        "btn_dialogue_next" to raw("通用", "对话继续按钮", true),
        "popup_confirm" to raw("通用", "确认弹窗中的确定按钮", true),
        "popup_notice" to raw("通用", "公告 / 提示弹窗"),

        // 派蒙菜单
        "paimon_menu" to raw("派蒙菜单", "左上角派蒙头像（打开菜单）", true),
        "menu_handbook" to raw("派蒙菜单", "冒险之证入口", true),
        "menu_quest" to raw("派蒙菜单", "任务入口", true),
        "menu_bag" to raw("派蒙菜单", "背包入口"),
        "menu_character" to raw("派蒙菜单", "角色入口"),
        "menu_event" to raw("派蒙菜单", "活动一览入口"),
        "menu_map" to raw("派蒙菜单", "地图入口"),
        "menu_wish" to raw("派蒙菜单", "祈愿入口"),
        "menu_battle_pass" to raw("派蒙菜单", "纪行入口"),

        // 冒险之证
        "handbook_tab_overview" to raw("冒险之证", "见闻页签"),
        "handbook_tab_commission" to raw("冒险之证", "委托页签", true),
        "handbook_tab_domain" to raw("冒险之证", "秘境页签"),
        "handbook_tab_bounty" to raw("冒险之证", "讨伐页签"),

        // 顶栏
        "resin_icon" to raw("顶栏", "原粹树脂图标"),
        "resin_full" to raw("顶栏", "树脂 1600/1600 文字"),
        "mora_icon" to raw("顶栏", "摩拉图标"),
        "team_char_1" to raw("顶栏", "左上角第一位角色头像"),
        "char_switch_ready" to raw("顶栏", "可切换角色的角色头像", true),
        "burst_ready" to raw("顶栏", "元素爆发可用标记", true),

        // 右侧功能栏
        "btn_map" to raw("右侧功能栏", "地图按钮"),
        "btn_character" to raw("右侧功能栏", "角色按钮"),
        "btn_bag" to raw("右侧功能栏", "背包按钮"),
        "btn_quest" to raw("右侧功能栏", "任务按钮"),
        "btn_event" to raw("右侧功能栏", "活动按钮"),
        "btn_shop" to raw("右侧功能栏", "商城按钮"),

        // 任务菜单
        "tab_quest_commission" to raw("任务界面", "委托页签", true),
        "btn_quest_accept" to raw("任务界面", "接取委托按钮", true),
        "btn_quest_go" to raw("任务界面", "前往按钮", true),
        "commission_done" to raw("任务界面", "委托完成提示", true),

        // 冒险家协会-委托
        "commission_row_1" to raw("冒险家协会-委托", "第一条每日委托条目", true),
        "commission_row_2" to raw("冒险家协会-委托", "第二条每日委托条目"),
        "commission_row_3" to raw("冒险家协会-委托", "第三条每日委托条目"),
        "commission_row_4" to raw("冒险家协会-委托", "第四条每日委托条目"),
        "btn_commission_go" to raw("冒险家协会-委托", "委托条目右侧的「前进」按钮", true),
        "btn_commission_finish" to raw("冒险家协会-委托", "已完成委托的「领取」按钮", true),
        "btn_commission_dispatch" to raw("冒险家协会-委托", "未开始委托的「派遣」按钮", true),
        "btn_commission_start" to raw("冒险家协会-委托", "开始委托按钮", true),
        "btn_commission_select_char" to raw("冒险家协会-委托", "选择角色按钮", true),
        "btn_commission_confirm" to raw("冒险家协会-委托", "确认委托按钮", true),
        "btn_reward_confirm" to raw("奖励结算", "确认奖励弹窗按钮", true),

        // 每日奖励 / 签到
        "btn_daily_reward" to raw("活动界面", "每日奖励入口"),
        "tab_sign_in" to raw("活动界面", "签到页签"),
        "btn_sign_in" to raw("每日奖励", "签到按钮"),
        "btn_sign_reward" to raw("每日奖励", "领取签到奖励"),

        // 地脉花
        "btn_leyline" to raw("地图界面", "地脉锚点按钮"),
        "leyline_row_1" to raw("地图-地脉", "第一个地脉"),
        "leyline_row_2" to raw("地图-地脉", "第二个地脉"),
        "btn_leyline_challenge" to raw("地图-地脉", "挑战按钮"),
        "btn_leyline_dispatch" to raw("地图-地脉", "派遣按钮"),

        // 秘境
        "btn_domain" to raw("秘境界面", "秘境入口"),
        "tab_domain_blessing" to raw("秘境-花之邀约", "花之邀约页签"),
        "tab_domain_weapon" to raw("秘境-武器", "武器页签"),
        "tab_domain_artifact" to raw("秘境-圣遗物", "圣遗物页签"),
        "domain_row_1" to raw("秘境-选择", "第一个可挑战秘境"),
        "domain_row_2" to raw("秘境-选择", "第二个可挑战秘境"),
        "btn_domain_challenge" to raw("秘境-选择", "挑战按钮"),
        "btn_team_setup" to raw("秘境-选择", "编队按钮"),
        "btn_team_auto_battle" to raw("编队界面", "自动战斗开关"),
        "btn_team_confirm" to raw("编队界面", "出发按钮"),
        "btn_battle_start" to raw("战斗界面", "开始战斗按钮", true),
        "btn_battle_skip" to raw("战斗界面", "跳过动画按钮"),
        "btn_domain_settle" to raw("战斗结算", "结算奖励按钮", true),
        "combat_settle" to raw("战斗结算", "战斗结束标志", true),

        // 派遣探索
        "btn_expedition" to raw("冒险家协会-派遣", "派遣探索入口"),
        "expedition_row_1" to raw("冒险家协会-派遣", "第一条派遣"),
        "expedition_row_2" to raw("冒险家协会-派遣", "第二条派遣"),
        "btn_expedition_dispatch" to raw("冒险家协会-派遣", "立即派遣按钮"),
        "btn_expedition_collect" to raw("冒险家协会-派遣", "领取派遣奖励"),

        // 背包 / 合成
        "btn_bag_filter" to raw("背包", "筛选按钮"),
        "btn_crafting_table" to raw("背包", "合成台入口"),
        "tab_crafting" to raw("合成台", "合成页签"),
        "btn_crafting_confirm" to raw("合成台", "合成按钮"),
        "btn_crafting_material" to raw("合成台", "材料选择"),

        // 纪行 / 活跃度
        "btn_battle_pass" to raw("活动界面", "纪行按钮"),
        "btn_activity_points" to raw("活动界面", "活动积分 / 活跃度入口"),
    )

    /** 全部模板名。 */
    fun names(): List<String> = table.keys.toList()

    /** 全部条目。 */
    fun all(): List<Entry> = table.map { (name, r) -> Entry(name, r.screen, r.desc, r.essential) }

    /** 每日委托链路必需的模板。 */
    fun essential(): List<Entry> = all().filter { it.essential }

    fun describe(name: String): String {
        val r = table[name] ?: return ""
        return "${r.screen} · ${r.desc}"
    }

    fun entry(name: String): Entry? = table[name]?.let { Entry(name, it.screen, it.desc, it.essential) }

    /** 缺少的模板（采集进度用）。 */
    fun missing(collected: Set<String>): List<String> =
        table.keys.filter { name ->
            val file = if (name.contains('.')) name else "$name.png"
            file !in collected
        }
}
