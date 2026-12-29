package com.maa.genshin.core

import org.json.JSONArray
import org.json.JSONObject

/** next / on_error 里的一项。 */
data class NodeAttr(val node: String, val jumpBack: Boolean)

/**
 * 流水线节点。兼容 MaaFramework 的 v1（平铺）与 v2（`{type, param}`）两种写法。
 */
class PipelineNode(val name: String, val raw: JSONObject) {

    // -- 识别 ---------------------------------------------------------------

    val recognitionType: String
    val recognitionParams: JSONObject

    // -- 动作 ---------------------------------------------------------------

    val actionType: String
    val actionParams: JSONObject

    init {
        val reco = raw.opt("recognition")
        if (reco is String) {
            recognitionType = reco
            recognitionParams = JSONObject()
            RECOGNITION_KEYS.forEach { key ->
                if (raw.has(key)) recognitionParams.put(key, raw.get(key))
            }
        } else if (reco is JSONObject) {
            recognitionType = reco.optString("type", "DirectHit")
            recognitionParams = JSONObject()
            val param = reco.optJSONObject("param")
            if (param != null) {
                param.keys().forEach { key -> recognitionParams.put(key, param.get(key)) }
            }
            reco.keys().forEach { key ->
                if (key != "type" && key != "param" && !recognitionParams.has(key)) {
                    recognitionParams.put(key, reco.get(key))
                }
            }
        } else {
            recognitionType = "DirectHit"
            recognitionParams = JSONObject()
        }

        val act = raw.opt("action")
        if (act is String) {
            actionType = act
            actionParams = JSONObject()
            ACTION_KEYS.forEach { key ->
                if (raw.has(key)) actionParams.put(key, raw.get(key))
            }
        } else if (act is JSONObject) {
            actionType = act.optString("type", "DoNothing")
            actionParams = JSONObject()
            val param = act.optJSONObject("param")
            if (param != null) {
                param.keys().forEach { key -> actionParams.put(key, param.get(key)) }
            }
            act.keys().forEach { key ->
                if (key != "type" && key != "param" && !actionParams.has(key)) {
                    actionParams.put(key, act.get(key))
                }
            }
        } else {
            actionType = "DoNothing"
            actionParams = JSONObject()
        }
    }

    // -- 通用属性 -----------------------------------------------------------

    val timeout: Int get() = raw.optInt("timeout", 20_000)
    val rateLimit: Int get() = raw.optInt("rate_limit", 500)
    val preDelay: Int get() = raw.optInt("pre_delay", 200)
    val postDelay: Int get() = raw.optInt("post_delay", 300)
    val repeat: Int get() = raw.optInt("repeat", 1)
    val repeatDelay: Int get() = raw.optInt("repeat_delay", 0)
    val preWaitFreezes: Int get() = raw.optInt("pre_wait_freezes", 0)
    val postWaitFreezes: Int get() = raw.optInt("post_wait_freezes", 0)
    val enabled: Boolean get() = raw.optBoolean("enabled", true)
    val inverse: Boolean get() = raw.optBoolean("inverse", false)
    val maxHit: Int get() = raw.optInt("max_hit", Int.MAX_VALUE)

    // -- 后继 ---------------------------------------------------------------

    fun resolveList(key: String): List<NodeAttr> {
        val raw = raw.opt(key) ?: return emptyList()
        val list = when (raw) {
            is String -> listOf(raw)
            is JSONArray -> (0 until raw.length()).map { raw.opt(it) }
            else -> return emptyList()
        }
        return list.mapNotNull { item ->
            when (item) {
                is String -> NodeAttr(item, false)
                is JSONObject -> {
                    val nodeName = item.optString("node", item.optString("name", ""))
                    if (nodeName.isEmpty()) null else NodeAttr(nodeName, item.optBoolean("jump_back", false))
                }
                else -> null
            }
        }
    }

    companion object {
        private val RECOGNITION_KEYS = setOf(
            "template", "threshold", "order_by", "index", "method", "green_mask",
            "roi", "roi_offset", "lower", "upper", "count", "rect", "detector", "ratio", "nodes", "name",
        )

        private val ACTION_KEYS = setOf(
            "target", "target_offset", "target_method",
            "begin", "begin_offset", "begin_method",
            "end", "end_offset", "end_method", "duration", "swipes", "dx", "dy",
            "key", "keycode", "text", "package", "command",
        )
    }
}

/** 节点集合。 */
class Pipeline(val nodes: Map<String, PipelineNode>) {
    operator fun get(name: String): PipelineNode? = nodes[name]
    fun contains(name: String): Boolean = nodes.containsKey(name)
    val names: Set<String> get() = nodes.keys
}
