"""任务基础类：封装找图、点击、等待等常用操作。"""

from __future__ import annotations

import time
from typing import Any, Dict, List, Optional, Sequence, Tuple

import numpy as np

from ..core.context import Box, HitResult, TaskContext
from ..core.logger import logger
from ..core.recognition import OCR, Relative, TemplateMatch


class TaskHelper:
    """给具体任务用的操作助手。"""

    def __init__(self, ctx: TaskContext) -> None:
        self.ctx = ctx
        self.tasker = ctx.tasker
        self.resource = ctx.tasker.resource
        self.controller = ctx.tasker.controller

    # -- 基础 ---------------------------------------------------------------
    def screenshot(self) -> Optional[np.ndarray]:
        return self.tasker.refresh_screenshot()

    def sleep(self, seconds: float) -> None:
        time.sleep(seconds)

    def stop_requested(self) -> bool:
        return bool(getattr(self.tasker, "_stop_requested", False))

    def _to_device(self, x: int, y: int) -> Tuple[int, int]:
        sx, sy = self.tasker.scale
        return int(round(x * sx)), int(round(y * sy))

    # -- 找图 ---------------------------------------------------------------
    def find_template(
        self,
        template: str,
        roi: Optional[Sequence[int]] = None,
        threshold: float = 0.7,
        timeout: float = 0.0,
    ) -> Optional[Box]:
        """在画面中查找模板，返回参考分辨率下的矩形。"""
        deadline = time.time() + timeout
        while True:
            image = self.screenshot()
            if image is not None:
                params: Dict[str, Any] = {"template": template, "threshold": threshold}
                if roi:
                    params["roi"] = list(roi)
                recognizer = TemplateMatch(params, self.resource, self.ctx)
                hits = recognizer.run(image)
                if hits:
                    return hits[0].box
            if time.time() >= deadline:
                return None
            time.sleep(0.4)

    def exists(self, template: str, roi: Optional[Sequence[int]] = None, threshold: float = 0.7) -> bool:
        return self.find_template(template, roi, threshold, timeout=0) is not None

    def ocr(self, roi: Optional[Sequence[int]] = None, timeout: float = 0.0) -> List[HitResult]:
        deadline = time.time() + timeout
        while True:
            image = self.screenshot()
            if image is not None:
                params: Dict[str, Any] = {}
                if roi:
                    params["roi"] = list(roi)
                hits = OCR(params, self.resource, self.ctx).run(image)
                if hits:
                    return hits
            if time.time() >= deadline:
                return []
            time.sleep(0.5)

    def ocr_text(self, roi: Optional[Sequence[int]] = None) -> str:
        return " ".join(hit.detail for hit in self.ocr(roi))

    # -- 点击 ---------------------------------------------------------------
    def click_box(self, box: Box) -> bool:
        x, y, w, h = box
        px, py = x + w // 2, y + h // 2
        dx, dy = self._to_device(px, py)
        logger.info(f"点击 ({dx}, {dy})")
        return self.controller.click(dx, dy)

    def click_template(
        self,
        template: str,
        timeout: float = 8.0,
        roi: Optional[Sequence[int]] = None,
        threshold: float = 0.7,
        required: bool = True,
    ) -> bool:
        """找到模板并点击。required=False 时找不到也不算失败。"""
        box = self.find_template(template, roi, threshold, timeout)
        if box is None:
            message = f"未找到模板：{template}"
            if required:
                logger.error(message)
            else:
                logger.info(message)
            return not required
        return self.click_box(box)

    def click_layout(self, name: str, required: bool = True) -> bool:
        """点击布局表中登记的坐标点（已由校准向导标定）。"""
        box = self.resource.layout_box(name)
        if box is None:
            if required:
                logger.error(f"布局项未标定：{name}")
            return not required
        return self.click_box(box)

    def click_relative(self, ratio_rect: Sequence[float], required: bool = True) -> bool:
        """按比例点击（临时手段，优先用校准后的布局表）。"""
        recognizer = Relative({"rect": list(ratio_rect)}, self.resource, self.ctx)
        image = self.screenshot()
        if image is None:
            return not required
        hits = recognizer.run(image)
        if not hits:
            return not required
        return self.click_box(hits[0].box)

    def swipe(self, begin: Sequence[float], end: Sequence[float], duration: int = 400, ratios: bool = True) -> bool:
        if ratios:
            image = self.screenshot()
            if image is None:
                return False
            h, w = image.shape[:2]
            x1, y1 = int(begin[0] * w), int(begin[1] * h)
            x2, y2 = int(end[0] * w), int(end[1] * h)
        else:
            x1, y1 = int(begin[0]), int(begin[1])
            x2, y2 = int(end[0]), int(end[1])
        dx1, dy1 = self._to_device(x1, y1)
        dx2, dy2 = self._to_device(x2, y2)
        logger.info(f"滑动 ({dx1}, {dy1}) -> ({dx2}, {dy2})")
        return self.controller.swipe(dx1, dy1, dx2, dy2, duration)

    # -- 组合 ---------------------------------------------------------------
    def close_popups(self, rounds: int = 3) -> int:
        """关闭常见弹窗（公告、提示、红点）。"""
        closed = 0
        for _ in range(rounds):
            closed_one = False
            for template in ("btn_close", "btn_back", "popup_confirm"):
                if self.exists(template):
                    self.click_template(template, timeout=0)
                    closed += 1
                    closed_one = True
                    self.sleep(0.6)
                    break
            if not closed_one:
                break
        return closed

    def back(self, times: int = 1) -> None:
        """返回上一界面。"""
        for _ in range(times):
            self.controller.key("KEYCODE_BACK")
            self.sleep(0.8)

    def wait_until_gone(self, template: str, timeout: float = 20.0) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if not self.exists(template):
                return True
            self.sleep(0.6)
        return False
