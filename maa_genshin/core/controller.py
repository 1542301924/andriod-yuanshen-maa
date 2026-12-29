"""控制器抽象基类。"""

from __future__ import annotations

from abc import ABC, abstractmethod
from typing import List, Optional, Tuple

import numpy as np


class Controller(ABC):
    """设备控制器接口，负责截图与输入。"""

    @abstractmethod
    def connect(self) -> bool:
        """建立连接，成功返回 True。"""

    @abstractmethod
    def disconnect(self) -> None:
        """断开连接。"""

    @abstractmethod
    def screencap(self) -> Optional[np.ndarray]:
        """截取屏幕，返回 BGR 图像；失败返回 None。"""

    @abstractmethod
    def click(self, x: int, y: int) -> bool:
        """点击屏幕坐标。"""

    @abstractmethod
    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration: int = 200) -> bool:
        """滑动。"""

    @abstractmethod
    def long_press(self, x: int, y: int, duration: int = 1000) -> bool:
        """长按。"""

    def scroll(self, x: int, y: int, dx: int, dy: int, duration: int = 500) -> bool:
        """在指定位置滚动，等价于一次带缓动的滑动。"""
        return self.swipe(x, y, x + dx, y + dy, duration)

    def input_text(self, text: str) -> bool:
        return False

    def key(self, keycode: str) -> bool:
        return False

    def start_app(self, package: str) -> bool:
        return False

    def stop_app(self, package: str) -> bool:
        return False

    def shell(self, command: str) -> str:
        return ""

    @property
    def device_info(self) -> dict:
        return {}

    def screen_size(self) -> Tuple[int, int]:
        """返回设备分辨率 (w, h)。"""
        return (1920, 1080)

    def list_devices(self) -> List[str]:
        return []
