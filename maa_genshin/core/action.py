"""动作层：点击、长按、滑动、滚动、启停应用、自定义动作等。"""

from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any, Dict, List, Optional, Sequence, Tuple

from .context import Box, HitResult, TaskContext
from .logger import logger


class Action(ABC):
    """动作基类。坐标统一使用参考分辨率，执行前换算到设备分辨率。"""

    type_name = "Base"

    def __init__(self, params: Dict[str, Any], resource, ctx: TaskContext) -> None:
        self.params = params
        self.resource = resource
        self.ctx = ctx

    # -- 工具 ---------------------------------------------------------------
    @property
    def controller(self):
        return self.ctx.tasker.controller

    def _scale(self) -> Tuple[float, float]:
        return self.ctx.tasker.scale

    def _to_device(self, x: int, y: int) -> Tuple[int, int]:
        sx, sy = self._scale()
        return int(round(x * sx)), int(round(y * sy))

    def _hit_box(self) -> Optional[Box]:
        node = self.ctx.task_detail.get("name", "")
        hit = self.ctx.last_hit(node)
        return hit.box if hit else None

    def resolve_target(self, value: Any, default: Optional[Box] = None) -> Optional[Box]:
        """把 target/begin/end 参数解析为参考分辨率下的矩形。"""
        if value is None:
            value = True
        if value is True:
            box = self._hit_box()
            if box is None:
                box = default
            return box
        if isinstance(value, str):
            if value.startswith("@"):
                return self.resource.layout_box(value[1:])
            other = self.ctx.last_hit(value)
            if other is not None:
                return other.box
            logger.warning(f"目标节点没有识别结果：{value}")
            return None
        if isinstance(value, (list, tuple)):
            numbers = [float(v) for v in value]
            if len(numbers) == 2:
                x, y = numbers
                return (int(x), int(y), 1, 1)
            if len(numbers) == 4:
                x, y, w, h = numbers
                return (int(x), int(y), int(w), int(h))
        return None

    def _point_in(self, box: Box, method: str = "Center") -> Tuple[int, int]:
        """在矩形内取点。"""
        import random

        x, y, w, h = box
        if w <= 1 or h <= 1:
            return x, y
        if method == "Uniform":
            return x + random.randint(0, w - 1), y + random.randint(0, h - 1)
        if method == "UniformInset":
            inset_x, inset_y = w // 4, h // 4
            if w - 2 * inset_x <= 0 or h - 2 * inset_y <= 0:
                return x + w // 2, y + h // 2
            return (
                x + inset_x + random.randint(0, w - 2 * inset_x - 1),
                y + inset_y + random.randint(0, h - 2 * inset_y - 1),
            )
        # Gaussian：越靠近中心概率越高
        for _ in range(10):
            px = random.randint(x, x + w - 1)
            py = random.randint(y, y + h - 1)
            dx = abs(px - (x + w / 2)) / (w / 2 + 1e-6)
            dy = abs(py - (y + h / 2)) / (h / 2 + 1e-6)
            if random.random() > (dx ** 2 + dy ** 2) / 2:
                return px, py
        return x + w // 2, y + h // 2

    @abstractmethod
    def run(self) -> bool:
        """执行动作，成功返回 True。"""


class DoNothing(Action):
    type_name = "DoNothing"

    def run(self) -> bool:
        return True


class Click(Action):
    type_name = "Click"

    def run(self) -> bool:
        box = self.resolve_target(self.params.get("target", True))
        if box is None:
            return False
        offset = self.params.get("target_offset") or [0, 0, 0, 0]
        x = box[0] + int(offset[0])
        y = box[1] + int(offset[1])
        method = self.params.get("target_method", "Gaussian")
        px, py = self._point_in((x, y, box[2], box[3]), method)
        dx, dy = self._to_device(px, py)
        logger.info(f"点击 ({dx}, {dy})")
        return self.controller.click(dx, dy)


class LongPress(Action):
    type_name = "LongPress"

    def run(self) -> bool:
        box = self.resolve_target(self.params.get("target", True))
        if box is None:
            return False
        offset = self.params.get("target_offset") or [0, 0, 0, 0]
        x = box[0] + int(offset[0])
        y = box[1] + int(offset[1])
        px, py = self._point_in((x, y, box[2], box[3]), self.params.get("target_method", "Gaussian"))
        dx, dy = self._to_device(px, py)
        duration = int(self.params.get("duration", 1000))
        logger.info(f"长按 ({dx}, {dy}) {duration}ms")
        return self.controller.long_press(dx, dy, duration)


class Swipe(Action):
    type_name = "Swipe"

    def run(self) -> bool:
        begin = self.resolve_target(self.params.get("begin", True))
        end = self.resolve_target(self.params.get("end", True))
        if begin is None or end is None:
            return False
        b_off = self.params.get("begin_offset") or [0, 0, 0, 0]
        e_off = self.params.get("end_offset") or [0, 0, 0, 0]
        bx, by = self._point_in(
            (begin[0] + int(b_off[0]), begin[1] + int(b_off[1]), begin[2], begin[3]),
            self.params.get("begin_method", "Gaussian"),
        )
        ex, ey = self._point_in(
            (end[0] + int(e_off[0]), end[1] + int(e_off[1]), end[2], end[3]),
            self.params.get("end_method", "Gaussian"),
        )
        duration = int(self.params.get("duration", 200))
        sx1, sy1 = self._to_device(bx, by)
        sx2, sy2 = self._to_device(ex, ey)
        logger.info(f"滑动 ({sx1}, {sy1}) -> ({sx2}, {sy2}) {duration}ms")
        return self.controller.swipe(sx1, sy1, sx2, sy2, duration)


class MultiSwipe(Action):
    type_name = "MultiSwipe"

    def run(self) -> bool:
        swipes = self.params.get("swipes") or []
        ok = True
        for item in swipes:
            begin = self.resolve_target(item.get("begin", True))
            end = self.resolve_target(item.get("end", True))
            if begin is None or end is None:
                ok = False
                continue
            bx, by = self._point_in(begin, "Gaussian")
            ex, ey = self._point_in(end, "Gaussian")
            sx1, sy1 = self._to_device(bx, by)
            sx2, sy2 = self._to_device(ex, ey)
            duration = int(item.get("duration", 200))
            logger.info(f"多指滑动 ({sx1}, {sy1}) -> ({sx2}, {sy2})")
            ok = self.controller.swipe(sx1, sy1, sx2, sy2, duration) and ok
        return ok


class Scroll(Action):
    type_name = "Scroll"

    def run(self) -> bool:
        box = self.resolve_target(self.params.get("target", True))
        if box is None:
            return False
        dx = int(self.params.get("dx", 0))
        dy = int(self.params.get("dy", -300))
        duration = int(self.params.get("duration", 500))
        cx, cy = self._point_in(box, "Center")
        sx, sy = self._to_device(cx, cy)
        logger.info(f"滚动 ({sx}, {sy}) dx={dx} dy={dy}")
        return self.controller.scroll(sx, sy, dx, dy, duration)


class ClickKey(Action):
    type_name = "ClickKey"

    def run(self) -> bool:
        key = self.params.get("key") or self.params.get("keycode")
        if not key:
            return False
        logger.info(f"按键 {key}")
        return self.controller.key(str(key))


class InputText(Action):
    type_name = "InputText"

    def run(self) -> bool:
        text = self.params.get("text", "")
        logger.info(f"输入文本 {text}")
        return self.controller.input_text(str(text))


class StartApp(Action):
    type_name = "StartApp"

    def run(self) -> bool:
        package = self.params.get("package") or self.resource.config.get("app_package", "")
        if not package:
            logger.error("未配置 app_package，无法启动应用")
            return False
        logger.info(f"启动应用 {package}")
        return self.controller.start_app(package)


class StopApp(Action):
    type_name = "StopApp"

    def run(self) -> bool:
        package = self.params.get("package") or self.resource.config.get("app_package", "")
        if not package:
            return False
        logger.info(f"停止应用 {package}")
        return self.controller.stop_app(package)


class StopTask(Action):
    type_name = "StopTask"

    def run(self) -> bool:
        logger.info("任务被节点终止")
        if self.ctx.tasker:
            self.ctx.tasker.request_stop()
        return True


class Shell(Action):
    type_name = "Shell"

    def run(self) -> bool:
        command = self.params.get("command", "")
        if not command:
            return False
        output = self.controller.shell(command)
        logger.info(f"Shell: {command} -> {output.strip()[:200]}")
        return True


class Screencap(Action):
    type_name = "Screencap"

    def run(self) -> bool:
        if self.ctx.tasker:
            self.ctx.tasker.push_screenshot()
        return True


class CustomAction(Action):
    """自定义动作：交给 Python 回调处理。"""

    type_name = "Custom"

    def run(self) -> bool:
        name = self.params.get("name", "")
        callback = self.resource.custom_actions.get(name)
        if callback is None:
            logger.warning(f"未注册的自定义动作：{name}")
            return False
        try:
            return bool(callback(self.ctx, dict(self.params)))
        except Exception as exc:  # 自定义动作异常不应中断整个流程
            logger.error(f"自定义动作 {name} 异常：{exc}")
            return False


ACTION_TYPES: Dict[str, type] = {
    "DoNothing": DoNothing,
    "Click": Click,
    "LongPress": LongPress,
    "Swipe": Swipe,
    "MultiSwipe": MultiSwipe,
    "Scroll": Scroll,
    "ClickKey": ClickKey,
    "LongPressKey": ClickKey,
    "InputText": InputText,
    "StartApp": StartApp,
    "StopApp": StopApp,
    "StopTask": StopTask,
    "Shell": Shell,
    "Screencap": Screencap,
    "Custom": CustomAction,
}
