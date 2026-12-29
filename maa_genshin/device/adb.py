"""ADB 控制器：连接安卓手机、截图、点击、滑动、启动/停止应用。"""

from __future__ import annotations

import os
import shutil
import subprocess
import time
from pathlib import Path
from typing import List, Optional, Sequence, Tuple

import numpy as np

from ..core.controller import Controller
from ..core.logger import logger


class AdbError(RuntimeError):
    pass


class AdbController(Controller):
    """通过 adb 命令行控制安卓设备。

    兼容三种连接方式：
    * 已通过 USB 连接并完成授权的设备（``adb devices`` 可见）
    * 无线调试：``host:port``，如 ``192.168.1.5:5555``
    * 模拟器端口
    """

    def __init__(self, serial: str = "", adb_path: str = "", timeout: int = 30) -> None:
        self.serial = serial
        self.adb_path = adb_path or self._find_adb()
        self.timeout = timeout
        self._size: Optional[Tuple[int, int]] = None

    # -- adb 定位 -----------------------------------------------------------
    @staticmethod
    def _find_adb() -> str:
        env = os.environ.get("ADB_PATH") or os.environ.get("MAA_ADB_PATH")
        if env and Path(env).exists():
            return env
        found = shutil.which("adb")
        if found:
            return found
        for candidate in (
            r"C:\platform-tools\adb.exe",
            "/usr/local/bin/adb",
            "/usr/bin/adb",
            str(Path.home() / "Library/Android/sdk/platform-tools/adb"),
            str(Path.home() / "Android/Sdk/platform-tools/adb"),
        ):
            if Path(candidate).exists():
                return candidate
        return "adb"

    @property
    def available(self) -> bool:
        return bool(shutil.which(self.adb_path) or Path(self.adb_path).exists())

    # -- 底层执行 -----------------------------------------------------------
    def _raw(self, args: Sequence[str], binary: bool = False, timeout: Optional[int] = None):
        cmd = [self.adb_path]
        if self.serial:
            cmd += ["-s", self.serial]
        cmd += list(args)
        try:
            proc = subprocess.run(
                cmd,
                capture_output=True,
                timeout=timeout or self.timeout,
            )
        except FileNotFoundError as exc:
            raise AdbError(f"未找到 adb 可执行文件：{self.adb_path}") from exc
        except subprocess.TimeoutExpired as exc:
            raise AdbError(f"adb 命令超时：{' '.join(cmd)}") from exc
        if proc.returncode != 0:
            stderr = proc.stderr.decode("utf-8", "ignore").strip()
            raise AdbError(stderr or f"adb 命令失败（{proc.returncode}）：{' '.join(cmd)}")
        return proc.stdout if binary else proc.stdout.decode("utf-8", "ignore")

    # -- 连接 ---------------------------------------------------------------
    def list_devices(self) -> List[str]:
        if not self.available:
            return []
        try:
            out = self._raw(["devices"], timeout=10)
        except AdbError:
            return []
        devices = []
        for line in out.splitlines()[1:]:
            line = line.strip()
            if not line or "\t" not in line:
                continue
            name, state = line.split("\t", 1)
            if state.strip() == "device":
                devices.append(name.strip())
        return devices

    def connect(self) -> bool:
        if not self.available:
            logger.error("未找到 adb，请安装 platform-tools 并把 adb 加入 PATH")
            return False
        if self.serial and ":" in self.serial:
            try:
                self._raw(["connect", self.serial], timeout=15)
            except AdbError as exc:
                logger.warning(f"无线连接失败：{exc}")
        devices = self.list_devices()
        if not devices:
            logger.error("未检测到可用设备，请检查 USB 调试授权或无线调试地址")
            return False
        if not self.serial:
            self.serial = devices[0]
        logger.info(f"已连接设备：{self.serial}")
        self._size = None
        return True

    def disconnect(self) -> None:
        if self.serial and ":" in self.serial:
            try:
                self._raw(["disconnect", self.serial], timeout=10)
            except AdbError:
                pass

    def device_info(self) -> dict:
        info: dict = {"serial": self.serial, "adb": self.adb_path}
        try:
            props = {}
            for key in ("ro.product.model", "ro.build.version.release", "ro.product.cpu.abi"):
                props[key] = self._raw(["shell", "getprop", key], timeout=10).strip()
            info.update(props)
        except AdbError:
            pass
        return info

    # -- 截图 ---------------------------------------------------------------
    def screencap(self) -> Optional[np.ndarray]:
        try:
            raw = self._raw(["exec-out", "screencap", "-p"], binary=True, timeout=60)
        except AdbError as exc:
            logger.warning(f"截图失败：{exc}")
            return None
        return self._decode(raw)

    @staticmethod
    def _decode(raw: bytes) -> Optional[np.ndarray]:
        import cv2

        data = raw
        # 部分设备 exec-out 会把 \r\n 转成 \n，需要修复 PNG 头
        if not data.startswith(b"\x89PNG"):
            data = data.replace(b"\r\n", b"\n")
        image = cv2.imdecode(np.frombuffer(data, dtype=np.uint8), cv2.IMREAD_COLOR)
        return image

    def screen_size(self) -> Tuple[int, int]:
        if self._size is not None:
            return self._size
        try:
            out = self._raw(["shell", "wm", "size"], timeout=10)
            # Physical size: 2400x1080
            for token in out.replace("\r", "").split():
                if "x" in token:
                    w, h = token.split("x", 1)
                    if w.isdigit() and h.isdigit():
                        self._size = (int(w), int(h))
                        return self._size
        except AdbError:
            pass
        self._size = (1920, 1080)
        return self._size

    # -- 输入 ---------------------------------------------------------------
    def click(self, x: int, y: int) -> bool:
        try:
            self._raw(["shell", "input", "tap", str(x), str(y)], timeout=15)
            return True
        except AdbError as exc:
            logger.warning(f"点击失败：{exc}")
            return False

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration: int = 200) -> bool:
        try:
            self._raw(
                ["shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(max(1, duration))],
                timeout=max(30, duration // 1000 + 20),
            )
            return True
        except AdbError as exc:
            logger.warning(f"滑动失败：{exc}")
            return False

    def long_press(self, x: int, y: int, duration: int = 1000) -> bool:
        return self.swipe(x, y, x, y, duration)

    def input_text(self, text: str) -> bool:
        try:
            self._raw(["shell", "input", "text", text], timeout=15)
            return True
        except AdbError:
            return False

    def key(self, keycode: str) -> bool:
        try:
            self._raw(["shell", "input", "keyevent", str(keycode)], timeout=15)
            return True
        except AdbError:
            return False

    # -- 应用 ---------------------------------------------------------------
    def start_app(self, package: str) -> bool:
        try:
            self._raw(
                [
                    "shell",
                    "monkey",
                    "-p",
                    package,
                    "-c",
                    "android.intent.category.LAUNCHER",
                    "1",
                ],
                timeout=30,
            )
            return True
        except AdbError as exc:
            logger.warning(f"启动应用失败：{exc}")
            return False

    def stop_app(self, package: str) -> bool:
        try:
            self._raw(["shell", "am", "force-stop", package], timeout=20)
            return True
        except AdbError:
            return False

    def shell(self, command: str) -> str:
        try:
            return self._raw(["shell", command], timeout=self.timeout)
        except AdbError as exc:
            logger.warning(str(exc))
            return ""


def wait_for_device(controller: AdbController, seconds: int = 60) -> bool:
    """等待设备就绪。"""
    deadline = time.time() + seconds
    while time.time() < deadline:
        if controller.list_devices():
            return True
        time.sleep(2)
    return False
