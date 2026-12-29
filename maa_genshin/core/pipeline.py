"""Pipeline 协议解析：兼容 MaaFramework 的 v1 / v2 写法。

v1::

    {"Node": {"recognition": "TemplateMatch", "action": "Click", "template": "x.png", "next": ["B"]}}

v2::

    {"Node": {"recognition": {"type": "TemplateMatch", "param": {"template": "x.png"}},
              "action": {"type": "Click", "param": {"target": [1, 2]}}}}
"""

from __future__ import annotations

from typing import Any, Dict, List, Optional, Tuple

# 节点中属于「识别参数」的字段（v1 平铺写法时使用）
_RECOGNITION_KEYS = {
    "template",
    "threshold",
    "order_by",
    "index",
    "method",
    "green_mask",
    "roi",
    "roi_offset",
    "lower",
    "upper",
    "count",
    "rect",
    "detector",
    "ratio",
    "nodes",
    "name",
}

# 节点中属于「动作参数」的字段（v1 平铺写法时使用）
_ACTION_KEYS = {
    "target",
    "target_offset",
    "target_method",
    "begin",
    "begin_offset",
    "begin_method",
    "end",
    "end_offset",
    "end_method",
    "duration",
    "swipes",
    "dx",
    "dy",
    "key",
    "keycode",
    "text",
    "package",
    "command",
}


def parse_recognition(node: Dict[str, Any]) -> Tuple[str, Dict[str, Any]]:
    """返回 (识别类型, 识别参数)。"""
    raw = node.get("recognition")
    if raw is None:
        return "DirectHit", {}
    if isinstance(raw, str):
        params = {k: v for k, v in node.items() if k in _RECOGNITION_KEYS}
        return raw, params
    if isinstance(raw, dict):
        rtype = raw.get("type", "DirectHit")
        params = dict(raw.get("param") or {})
        # v2 里也可能直接把字段平铺在 recognition 对象上
        for key, value in raw.items():
            if key not in ("type", "param") and key not in params:
                params[key] = value
        return rtype, params
    return "DirectHit", {}


def parse_action(node: Dict[str, Any]) -> Tuple[str, Dict[str, Any]]:
    """返回 (动作类型, 动作参数)。"""
    raw = node.get("action")
    if raw is None:
        return "DoNothing", {}
    if isinstance(raw, str):
        params = {k: v for k, v in node.items() if k in _ACTION_KEYS}
        return raw, params
    if isinstance(raw, dict):
        atype = raw.get("type", "DoNothing")
        params = dict(raw.get("param") or {})
        for key, value in raw.items():
            if key not in ("type", "param") and key not in params:
                params[key] = value
        return atype, params
    return "DoNothing", {}


class Pipeline:
    """节点集合，提供查询与后继解析。"""

    def __init__(self, nodes: Optional[Dict[str, Dict[str, Any]]] = None) -> None:
        self.nodes: Dict[str, Dict[str, Any]] = nodes or {}

    def __contains__(self, name: str) -> bool:
        return name in self.nodes

    def __getitem__(self, name: str) -> Dict[str, Any]:
        return self.nodes[name]

    def get(self, name: str) -> Optional[Dict[str, Any]]:
        return self.nodes.get(name)

    def names(self) -> List[str]:
        return list(self.nodes.keys())

    def merge(self, other: Dict[str, Dict[str, Any]]) -> None:
        for name, node in other.items():
            if name in self.nodes and isinstance(self.nodes[name], dict) and isinstance(node, dict):
                merged = dict(self.nodes[name])
                merged.update(node)
                self.nodes[name] = merged
            else:
                self.nodes[name] = node

    # -- 后继解析 -----------------------------------------------------------
    @staticmethod
    def resolve_list(node: Dict[str, Any], key: str) -> List[Dict[str, Any]]:
        """把 next / on_error 字段统一解析成 [{node, jump_back}] 列表。"""
        raw = node.get(key)
        if raw is None:
            return []
        if isinstance(raw, (str, dict)):
            raw = [raw]
        result: List[Dict[str, Any]] = []
        for item in raw:
            if isinstance(item, str):
                result.append({"node": item, "jump_back": False})
            elif isinstance(item, dict):
                name = item.get("node") or item.get("name")
                if name:
                    result.append({"node": name, "jump_back": bool(item.get("jump_back", False))})
        return result
