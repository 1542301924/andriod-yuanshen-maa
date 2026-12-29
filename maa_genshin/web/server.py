"""本地网页面板后端（Flask）。

提供三类能力：
1. 控制台：查看状态/截图/日志，启动与停止日常任务；
2. 校准：在截图上点选坐标或框选区域，写入 ``genshin_layout.json``；
3. 模板采集：框选并保存找图素材到 ``resources/image/``。
"""

from __future__ import annotations

import base64
import threading
import time
from pathlib import Path
from typing import Any, Dict, List, Optional

import cv2
import numpy as np

from ..core.context import TaskContext
from ..core.logger import logger
from ..core.resource import Resource
from ..core.tasker import TaskStatus, Tasker
from ..device.adb import AdbController
from ..tasks import registry as task_registry
from ..tasks.templates import checklist


class AppState:
    """面板的全局状态。"""

    def __init__(self, root: Path) -> None:
        self.root = root
        self.resource = Resource(root)
        self.controller: Optional[AdbController] = None
        self.tasker: Optional[Tasker] = None
        self.thread: Optional[threading.Thread] = None
        self._screenshot_cache: Optional[np.ndarray] = None
        self._screenshot_time = 0.0
        self._lock = threading.Lock()
        task_registry.register(self.resource)

    # -- 设备 ---------------------------------------------------------------
    def ensure_controller(self) -> AdbController:
        if self.controller is None:
            config = self.resource.config
            self.controller = AdbController(
                serial=config.get("device", ""),
                adb_path=config.get("adb_path", ""),
            )
        return self.controller

    def connect(self, serial: str = "", adb_path: str = "") -> Dict[str, Any]:
        config = self.resource.config
        if serial:
            config["device"] = serial
        if adb_path:
            config["adb_path"] = adb_path
        self.resource.save_config()
        self.controller = AdbController(
            serial=config.get("device", ""),
            adb_path=config.get("adb_path", ""),
        )
        ok = self.controller.connect()
        if ok:
            self.tasker = Tasker(self.resource, self.controller)
            self._bind_events()
            logger.info("设备连接成功")
        return {"ok": ok, "devices": self.controller.list_devices(), "info": self.controller.device_info}

    def _bind_events(self) -> None:
        if self.tasker is None:
            return
        self.tasker.on("screenshot", lambda payload: None)

    # -- 截图 ---------------------------------------------------------------
    def screenshot(self, max_age: float = 0.4) -> Optional[np.ndarray]:
        with self._lock:
            now = time.time()
            if self._screenshot_cache is not None and now - self._screenshot_time < max_age:
                return self._screenshot_cache
        if self.controller is None:
            return None
        image = self.controller.screencap()
        if image is None:
            return None
        ref_w, ref_h = self.resource.reference_resolution
        normalized = cv2.resize(image, (ref_w, ref_h), interpolation=cv2.INTER_AREA)
        with self._lock:
            self._screenshot_cache = normalized
            self._screenshot_time = time.time()
        return normalized

    def screenshot_jpeg(self) -> Optional[bytes]:
        image = self.screenshot()
        if image is None:
            image = self._placeholder()
        if image is None:
            return None
        ok, buffer = cv2.imencode(".jpg", image, [int(cv2.IMWRITE_JPEG_QUALITY), 82])
        if not ok:
            return None
        return buffer.tobytes()

    @staticmethod
    def _placeholder() -> Optional[np.ndarray]:
        """没有设备时画一张占位图，避免前端出现破图。"""
        try:
            canvas = np.full((1080, 1920, 3), 18, dtype=np.uint8)
            cv2.putText(
                canvas,
                "No device connected",
                (660, 540),
                cv2.FONT_HERSHEY_SIMPLEX,
                1.6,
                (90, 100, 120),
                3,
                cv2.LINE_AA,
            )
            return canvas
        except Exception:
            return None

    # -- 任务 ---------------------------------------------------------------
    def start(self, task_key: str, selected: Optional[List[str]] = None) -> Dict[str, Any]:
        if self.thread and self.thread.is_alive():
            return {"ok": False, "message": "已有任务在运行"}
        if self.controller is None:
            return {"ok": False, "message": "请先连接设备"}
        if self.tasker is None:
            self.tasker = Tasker(self.resource, self.controller)

        entry = f"Task_{task_key.capitalize()}"
        mapping = {
            "daily_reward": "Task_DailyReward",
            "commission": "Task_Commission",
            "expedition": "Task_Expedition",
            "leyline": "Task_Leyline",
            "domain": "Task_Domain",
            "crafting": "Task_Crafting",
            "daily": "Task_Daily",
        }
        entry = mapping.get(task_key, entry)
        if entry not in self.resource.pipeline:
            return {"ok": False, "message": f"未找到流水线节点 {entry}"}

        self.tasker.request_stop()
        self.tasker = Tasker(self.resource, self.controller)
        self.tasker.set_data("selected_tasks", selected or [])
        self.tasker.post_task(entry)

        def runner():
            try:
                self.tasker.run()
            except Exception as exc:
                logger.error(f"任务异常终止：{exc}")

        self.thread = threading.Thread(target=runner, daemon=True)
        self.thread.start()
        return {"ok": True, "message": f"已启动 {task_key}"}

    def stop(self) -> Dict[str, Any]:
        if self.tasker:
            self.tasker.request_stop()
            return {"ok": True, "message": "已请求停止"}
        return {"ok": False, "message": "没有正在运行的任务"}

    def status(self) -> Dict[str, Any]:
        tasker = self.tasker
        return {
            "running": bool(self.thread and self.thread.is_alive()),
            "status": tasker.status if tasker else TaskStatus.IDLE,
            "current_task": tasker.current_task if tasker else None,
            "device": self.controller.list_devices() if self.controller else [],
            "connected": bool(self.controller and self.controller.list_devices()),
            "tasks": task_registry.task_list(),
            "app_package": self.resource.config.get("app_package", ""),
            "reference_resolution": list(self.resource.reference_resolution),
        }

    # -- 校准 ---------------------------------------------------------------
    def layout_entries(self) -> List[Dict[str, Any]]:
        return self.resource.layout_entries()

    def save_layout_entry(self, name: str, kind: str, value: List[float]) -> bool:
        self.resource.set_layout(name, kind, value)
        return self.resource.save_layout()

    # -- 模板 ---------------------------------------------------------------
    def template_status(self) -> List[Dict[str, Any]]:
        existing = {self.resource.normalize_template_name(p) for p in self.resource.list_templates()}
        items = []
        for item in checklist():
            key = self.resource.normalize_template_name(item["name"])
            items.append({**item, "exists": key in existing})
        return items

    def save_template(self, name: str, crop: np.ndarray) -> bool:
        return self.resource.save_template(name, crop)


def create_app(state: AppState):
    from flask import Flask, jsonify, request, send_from_directory

    app = Flask(__name__, static_folder="static", static_url_path="/static")

    # -- 控制台 -------------------------------------------------------------
    @app.get("/")
    def index():
        return send_from_directory(app.static_folder, "index.html")

    @app.get("/api/status")
    def api_status():
        return jsonify(state.status())

    @app.get("/api/logs")
    def api_logs():
        offset = request.args.get("offset", default=0, type=int)
        return jsonify({"logs": logger.records(offset)})

    @app.get("/api/screenshot")
    def api_screenshot():
        data = state.screenshot_jpeg()
        if data is None:
            return jsonify({"ok": False}), 404
        return app.response_class(data, mimetype="image/jpeg")

    @app.post("/api/connect")
    def api_connect():
        payload = request.get_json(silent=True) or {}
        return jsonify(state.connect(payload.get("serial", ""), payload.get("adb_path", "")))

    @app.post("/api/run")
    def api_run():
        payload = request.get_json(silent=True) or {}
        return jsonify(state.start(payload.get("task", "daily"), payload.get("selected")))

    @app.post("/api/stop")
    def api_stop():
        return jsonify(state.stop())

    @app.post("/api/config")
    def api_config():
        payload = request.get_json(silent=True) or {}
        state.resource.config.update(payload)
        state.resource.save_config()
        return jsonify({"ok": True})

    @app.post("/api/launch")
    def api_launch():
        package = state.resource.config.get("app_package", "")
        if not package:
            return jsonify({"ok": False, "message": "未配置客户端包名"}), 400
        controller = state.ensure_controller()
        if not controller.list_devices():
            return jsonify({"ok": False, "message": "设备未连接"}), 400
        ok = controller.start_app(package)
        return jsonify({"ok": ok, "package": package})

    # -- 校准 ---------------------------------------------------------------
    @app.get("/api/layout")
    def api_layout():
        return jsonify({"entries": state.layout_entries()})

    @app.post("/api/layout")
    def api_layout_save():
        payload = request.get_json(silent=True) or {}
        name = payload.get("name")
        kind = payload.get("kind", "point")
        value = payload.get("value") or []
        if not name or not value:
            return jsonify({"ok": False, "message": "参数不完整"}), 400
        ok = state.save_layout_entry(name, kind, [float(v) for v in value])
        return jsonify({"ok": ok})

    # -- 模板采集 -----------------------------------------------------------
    @app.get("/api/templates")
    def api_templates():
        return jsonify({"templates": state.template_status()})

    @app.post("/api/template")
    def api_template_save():
        payload = request.get_json(silent=True) or {}
        name = payload.get("name")
        data = payload.get("image")
        if not name or not data:
            return jsonify({"ok": False, "message": "参数不完整"}), 400
        try:
            raw = base64.b64decode(data.split(",")[-1])
        except Exception:
            return jsonify({"ok": False, "message": "图片数据损坏"}), 400
        buffer = np.frombuffer(raw, dtype=np.uint8)
        image = cv2.imdecode(buffer, cv2.IMREAD_COLOR)
        if image is None:
            return jsonify({"ok": False, "message": "无法解析图片"}), 400
        ok = state.save_template(name, image)
        return jsonify({"ok": ok, "name": name})

    return app


def run_server(root: Path, host: str = "127.0.0.1", port: int = 5173, debug: bool = False) -> None:
    state = AppState(root)
    app = create_app(state)
    logger.info(f"网页面板已启动：http://{host}:{port}")
    app.run(host=host, port=port, debug=debug, threaded=True)
