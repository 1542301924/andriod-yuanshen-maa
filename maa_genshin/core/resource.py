"""资源管理：配置、布局表、流水线节点、模板图片。"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

import cv2
import numpy as np

from .context import Box, TaskContext
from .logger import logger
from .pipeline import Pipeline, parse_action, parse_recognition


class Resource:
    """加载并持有全部运行资源。"""

    def __init__(self, root: Path) -> None:
        self.root = Path(root)
        self.resource_dir = self.root / "resources"
        self.pipeline_dir = self.resource_dir / "pipeline"
        self.image_dir = self.resource_dir / "image"
        self.layout_path = self.resource_dir / "genshin_layout.json"
        self.config_path = self.resource_dir / "config.json"

        self.config: Dict[str, Any] = {}
        self.layout: Dict[str, Any] = {"points": {}, "rois": {}}
        self.pipeline = Pipeline()
        self.custom_actions: Dict[str, Callable] = {}
        self.custom_recognitions: Dict[str, Callable] = {}
        self._templates: Dict[str, Optional[np.ndarray]] = {}

        self.load()

    # -- 加载 ---------------------------------------------------------------
    def load(self) -> None:
        self.config = self._read_json(self.config_path, {})
        self.layout = self._read_json(self.layout_path, {"points": {}, "rois": {}})
        self.layout.setdefault("points", {})
        self.layout.setdefault("rois", {})
        self._templates.clear()
        self.load_pipeline()

    def load_pipeline(self) -> None:
        self.pipeline = Pipeline()
        if not self.pipeline_dir.exists():
            logger.warning(f"流水线目录不存在：{self.pipeline_dir}")
            return
        for path in sorted(self.pipeline_dir.glob("*.json")):
            if path.name.startswith("."):
                continue
            data = self._read_json(path, {})
            if not isinstance(data, dict):
                continue
            nodes = data.get("pipeline") if isinstance(data.get("pipeline"), dict) else data
            self.pipeline.merge({k: v for k, v in nodes.items() if isinstance(v, dict)})
        logger.info(f"已加载 {len(self.pipeline.names())} 个流水线节点")

    @staticmethod
    def _read_json(path: Path, default: Any) -> Any:
        if not path.exists():
            return default
        try:
            with path.open("r", encoding="utf-8") as fp:
                return json.load(fp)
        except (OSError, json.JSONDecodeError) as exc:
            logger.error(f"读取 {path.name} 失败：{exc}")
            return default

    def save_layout(self) -> bool:
        try:
            with self.layout_path.open("w", encoding="utf-8") as fp:
                json.dump(self.layout, fp, ensure_ascii=False, indent=2)
            return True
        except OSError as exc:
            logger.error(f"保存布局表失败：{exc}")
            return False

    def save_config(self) -> bool:
        try:
            with self.config_path.open("w", encoding="utf-8") as fp:
                json.dump(self.config, fp, ensure_ascii=False, indent=2)
            return True
        except OSError as exc:
            logger.error(f"保存配置失败：{exc}")
            return False

    # -- 参考分辨率 ---------------------------------------------------------
    @property
    def reference_resolution(self) -> Tuple[int, int]:
        ref = self.config.get("reference_resolution") or [1920, 1080]
        return int(ref[0]), int(ref[1])

    # -- 布局表 -------------------------------------------------------------
    def layout_box(self, name: str) -> Optional[Box]:
        """按名称取出布局表中的矩形（参考分辨率下的像素）。"""
        ref_w, ref_h = self.reference_resolution
        rect = self.layout.get("rois", {}).get(name)
        if rect:
            left, top, width, height = [float(v) for v in rect]
            return (
                int(round(left * ref_w)),
                int(round(top * ref_h)),
                max(1, int(round(width * ref_w))),
                max(1, int(round(height * ref_h))),
            )
        point = self.layout.get("points", {}).get(name)
        if point:
            x, y = [float(v) for v in point]
            return (int(round(x * ref_w)), int(round(y * ref_h)), 1, 1)
        logger.warning(f"布局表中没有找到 {name}")
        return None

    def layout_entries(self) -> List[Dict[str, Any]]:
        """列出全部可校准项。"""
        entries: List[Dict[str, Any]] = []
        for name, point in self.layout.get("points", {}).items():
            entries.append({"name": name, "kind": "point", "value": point})
        for name, rect in self.layout.get("rois", {}).items():
            entries.append({"name": name, "kind": "roi", "value": rect})
        return entries

    def set_layout(self, name: str, kind: str, value: List[float]) -> None:
        if kind == "point":
            self.layout.setdefault("points", {})[name] = [float(v) for v in value]
        else:
            self.layout.setdefault("rois", {})[name] = [float(v) for v in value]

    # -- 模板 ---------------------------------------------------------------
    @staticmethod
    def normalize_template_name(name: str) -> str:
        """模板名允许不带扩展名，统一补成 .png。"""
        if not name:
            return name
        base = Path(name).name
        if "." not in base:
            return base + ".png"
        return name

    def load_template(self, name: str) -> Optional[np.ndarray]:
        """按名称读取模板图。

        模板必须是在 **参考分辨率** 下裁剪的（网页面板的采集器就是按这个规则截的），
        因此这里不做任何缩放，直接原样使用。
        """
        if not name:
            return None
        key = self.normalize_template_name(name)
        if key in self._templates:
            return self._templates[key]
        path = self.image_dir / key
        image = None
        if path.exists():
            image = cv2.imread(str(path), cv2.IMREAD_COLOR)
        self._templates[key] = image
        return image

    def template_path(self, name: str) -> Path:
        return self.image_dir / self.normalize_template_name(name)

    def save_template(self, name: str, image: np.ndarray) -> bool:
        self.image_dir.mkdir(parents=True, exist_ok=True)
        path = self.template_path(name)
        try:
            data = np.ascontiguousarray(image.astype(np.uint8))
            if not cv2.imwrite(str(path), data):
                logger.error(f"保存模板 {name} 失败：写入返回 False")
                return False
            self._templates.pop(self.normalize_template_name(name), None)
            return True
        except Exception as exc:
            logger.error(f"保存模板 {name} 失败：{exc}")
            return False

    def list_templates(self) -> List[str]:
        if not self.image_dir.exists():
            return []
        return sorted(p.name for p in self.image_dir.rglob("*") if p.is_file())

    # -- 识别 / 动作构建 ----------------------------------------------------
    def build_recognition(self, node_name: str, ctx: TaskContext):
        from . import recognition as recog

        node = self.pipeline.get(node_name)
        if node is None:
            logger.warning(f"节点不存在：{node_name}")
            return None
        rtype, params = parse_recognition(node)
        params = self._expand_params(params)
        cls = recog.RECOGNITION_TYPES.get(rtype)
        if cls is None:
            logger.warning(f"未知的识别类型：{rtype}（节点 {node_name}）")
            return None
        return cls(params, self, ctx)

    def build_action(self, node: Dict[str, Any], ctx: TaskContext):
        from . import action as act

        atype, params = parse_action(node)
        cls = act.ACTION_TYPES.get(atype)
        if cls is None:
            logger.warning(f"未知的动作类型：{atype}")
            return None
        return cls(params, self, ctx)

    def _expand_params(self, params: Dict[str, Any]) -> Dict[str, Any]:
        """把 "@名称" 形式的 roi 展开为布局表中的矩形。"""
        expanded = dict(params)
        roi = expanded.get("roi")
        if isinstance(roi, str) and roi.startswith("@"):
            box = self.layout_box(roi[1:])
            if box:
                expanded["roi"] = list(box)
        return expanded
