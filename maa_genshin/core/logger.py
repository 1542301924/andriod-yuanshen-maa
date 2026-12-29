"""日志模块。参考 MaaFramework 的 MaaLog 接口风格，提供分级日志与内存环形缓冲。"""

from __future__ import annotations

import logging
import sys
import time
from collections import deque
from pathlib import Path
from typing import Callable, Deque, Dict, List, Optional

_LEVELS = {
    "debug": logging.DEBUG,
    "info": logging.INFO,
    "warning": logging.WARNING,
    "error": logging.ERROR,
    "trace": logging.DEBUG,
}


class Logger:
    """全局单例式日志器，同时把记录推送给订阅者（网页面板用）。"""

    _instance: Optional["Logger"] = None

    def __init__(self, level: str = "info", log_dir: Optional[Path] = None) -> None:
        self._level = _LEVELS.get(level.lower(), logging.INFO)
        self._records: Deque[Dict[str, object]] = deque(maxlen=2000)
        self._subscribers: List[Callable[[Dict[str, object]], None]] = []
        self._logger = logging.getLogger("maa_genshin")

        if not self._logger.handlers:
            handler = logging.StreamHandler(sys.stdout)
            handler.setFormatter(logging.Formatter("[%(asctime)s][%(levelname)s] %(message)s", "%H:%M:%S"))
            self._logger.addHandler(handler)
            self._logger.setLevel(self._level)
            self._logger.propagate = False

        if log_dir is not None:
            log_dir.mkdir(parents=True, exist_ok=True)
            file_handler = logging.FileHandler(log_dir / f"run-{time.strftime('%Y%m%d')}.log", encoding="utf-8")
            file_handler.setFormatter(logging.Formatter("[%(asctime)s][%(levelname)s] %(message)s"))
            self._logger.addHandler(file_handler)

    # -- 单例 ---------------------------------------------------------------
    @classmethod
    def instance(cls) -> "Logger":
        if cls._instance is None:
            cls._instance = cls()
        return cls._instance

    # -- 订阅 ---------------------------------------------------------------
    def subscribe(self, callback: Callable[[Dict[str, object]], None]) -> None:
        self._subscribers.append(callback)

    def unsubscribe(self, callback: Callable[[Dict[str, object]], None]) -> None:
        if callback in self._subscribers:
            self._subscribers.remove(callback)

    def records(self, offset: int = 0) -> List[Dict[str, object]]:
        return list(self._records)[offset:]

    # -- 输出 ---------------------------------------------------------------
    def log(self, level: str, message: str) -> None:
        level = level.lower()
        if _LEVELS.get(level, logging.INFO) < self._level:
            return
        record: Dict[str, object] = {
            "time": time.strftime("%H:%M:%S"),
            "level": level,
            "message": message,
        }
        self._records.append(record)
        self._logger.log(_LEVELS.get(level, logging.INFO), message)
        for callback in list(self._subscribers):
            try:
                callback(record)
            except Exception:  # 订阅者异常不应影响主流程
                pass

    def debug(self, message: str) -> None:
        self.log("debug", message)

    def info(self, message: str) -> None:
        self.log("info", message)

    def warning(self, message: str) -> None:
        self.log("warning", message)

    def error(self, message: str) -> None:
        self.log("error", message)

    def set_level(self, level: str) -> None:
        self._level = _LEVELS.get(level.lower(), logging.INFO)
        self._logger.setLevel(self._level)


logger = Logger.instance()
