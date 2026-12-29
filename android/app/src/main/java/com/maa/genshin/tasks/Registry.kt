package com.maa.genshin.tasks

import com.maa.genshin.core.CustomRegistry
import com.maa.genshin.core.Resource
import com.maa.genshin.core.TaskContext

/** 一个日常项目。 */
data class TaskItem(
    val key: String,
    val title: String,
    val desc: String,
    val enabled: Boolean,
    /** 流水线入口节点名。 */
    val entry: String,
)

/** 日常项目注册表。 */
object Registry {

    private val items = mutableListOf<TaskItem>()

    init {
        items += TaskItem(
            "commission", "每日委托",
            "接取并完成 4 条每日委托，自动战斗后领取奖励",
            true,
            "Task_Commission",
        )
    }

    fun list(): List<TaskItem> = items.toList()

    /** 按 key 找项目。 */
    fun find(key: String): TaskItem? = items.firstOrNull { it.key == key }

    /**
     * 把各项日常注册成流水线可调用的自定义动作。
     */
    fun register(resource: Resource) {
        CustomRegistry.actions["task_commission"] = { ctx, _ ->
            val helper = TaskHelper(ctx, resource, ctx.controller!!)
            Commission.run(ctx, helper)
        }
    }
}
