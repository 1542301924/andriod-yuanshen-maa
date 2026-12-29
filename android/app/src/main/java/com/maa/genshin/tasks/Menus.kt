package com.maa.genshin.tasks

/** 派蒙菜单与冒险之证导航。 */
object Menus {

    const val MENU_HANDBOOK = "menu_handbook"
    const val MENU_QUEST = "menu_quest"
    const val MENU_BAG = "menu_bag"
    const val MENU_CHARACTER = "menu_character"
    const val MENU_EVENT = "menu_event"
    const val MENU_MAP = "menu_map"

    const val TAB_OVERVIEW = "handbook_tab_overview"
    const val TAB_COMMISSION = "handbook_tab_commission"
    const val TAB_DOMAIN = "handbook_tab_domain"
    const val TAB_BOUNTY = "handbook_tab_bounty"

    /** 打开派蒙菜单。 */
    fun openPaimonMenu(h: TaskHelper): Boolean {
        if (h.exists(MENU_HANDBOOK)) return true
        if (!h.clickTemplate("paimon_menu", timeoutMs = 10_000, required = false)) {
            h.ctx.logger("未找到派蒙菜单按钮")
            return false
        }
        h.sleep(1200)
        return true
    }

    /** 进入冒险之证。 */
    fun openHandbook(h: TaskHelper): Boolean {
        if (h.exists(TAB_COMMISSION)) return true
        if (!openPaimonMenu(h)) return false
        if (!h.clickTemplate(MENU_HANDBOOK, timeoutMs = 10_000, required = false)) {
            h.ctx.logger("派蒙菜单里没有找到「冒险之证」")
            return false
        }
        h.sleep(1500)
        return h.exists(TAB_COMMISSION) || h.exists(TAB_OVERVIEW)
    }

    /** 进入任务菜单。 */
    fun openQuestMenu(h: TaskHelper): Boolean {
        if (h.exists("tab_quest_commission")) return true
        if (!h.clickTemplate("btn_quest", timeoutMs = 8000, required = false)) {
            if (!openPaimonMenu(h)) return false
            if (!h.clickTemplate(MENU_QUEST, timeoutMs = 8000, required = false)) {
                h.ctx.logger("找不到任务菜单入口")
                return false
            }
            h.sleep(1500)
            return true
        }
        h.sleep(1500)
        return true
    }

    /** 打开大地图。 */
    fun openMap(h: TaskHelper): Boolean {
        if (h.exists("btn_leyline")) return true
        if (!h.clickTemplate("btn_map", timeoutMs = 8000, required = false)) {
            h.ctx.logger("找不到大地图入口")
            return false
        }
        h.sleep(1800)
        return true
    }

    /** 切换冒险之证页签。 */
    fun switchHandbookTab(h: TaskHelper, tab: String): Boolean {
        if (!h.clickTemplate(tab, timeoutMs = 6000, required = false)) {
            h.ctx.logger("冒险之证里没有找到页签 $tab")
            return false
        }
        h.sleep(1000)
        return true
    }
}
