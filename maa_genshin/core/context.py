"""运行时上下文：保存任务节点配置、识别结果与锚点。"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Tuple

Box = Tuple[int, int, int, int]  # x, y, w, h


@dataclass
class HitResult:
    """一次识别的命中结果。"""

    box: Box
    score: float = 0.0
    detail: str = ""

    @property
    def center(self) -> Tuple[int, int]:
        x, y, w, h = self.box
        return x + w // 2, y + h // 2


@dataclass
class TaskContext:
    """流水线执行期间的上下文，语义对齐 MaaFramework 的 TaskContext。"""

    task_detail: Dict[str, Any] = field(default_factory=dict)
    pipeline: Dict[str, Dict[str, Any]] = field(default_factory=dict)
    hits: Dict[str, List[HitResult]] = field(default_factory=dict)
    anchors: Dict[str, str] = field(default_factory=dict)
    hit_count: Dict[str, int] = field(default_factory=dict)
    data: Dict[str, Any] = field(default_factory=dict)
    tasker: Any = None

    # -- 识别结果 -----------------------------------------------------------
    def set_hits(self, node: str, results: List[HitResult]) -> None:
        self.hits[node] = results

    def get_hits(self, node: str) -> List[HitResult]:
        return self.hits.get(node, [])

    def last_hit(self, node: str) -> Optional[HitResult]:
        results = self.hits.get(node)
        return results[0] if results else None

    # -- 锚点 ---------------------------------------------------------------
    def set_anchor(self, name: str, node: str) -> None:
        self.anchors[name] = node

    def get_anchor(self, name: str) -> Optional[str]:
        return self.anchors.get(name)

    # -- 命中次数 -----------------------------------------------------------
    def bump(self, node: str) -> int:
        self.hit_count[node] = self.hit_count.get(node, 0) + 1
        return self.hit_count[node]

    def count(self, node: str) -> int:
        return self.hit_count.get(node, 0)
