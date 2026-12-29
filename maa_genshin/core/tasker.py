"""任务调度器：按 MaaFramework 的流水线语义执行节点。

执行模型（与 MaaFramework 文档一致）：

* 当前节点持有一个 ``next`` 候选列表，每轮按顺序对候选节点做识别，
  命中第一个即执行其动作，并把游标移到该节点；
* 候选全部未命中且超过 ``timeout`` 时，转入当前节点的 ``on_error``；
* 动作执行失败时，同样转入该节点的 ``on_error``。
"""

from __future__ import annotations

import time
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

import cv2
import numpy as np

from .context import Box, HitResult, TaskContext
from .logger import logger
from .resource import Resource


class TaskStatus:
    IDLE = "idle"
    RUNNING = "running"
    SUCCESS = "success"
    FAILED = "failed"
    STOPPED = "stopped"


class Tasker:
    """流水线执行器。"""

    def __init__(self, resource: Resource, controller) -> None:
        self.resource = resource
        self.controller = controller
        self.status = TaskStatus.IDLE
        self.current_task: Optional[str] = None
        self._queue: List[str] = []
        self._stop_requested = False
        self._ctx = TaskContext(pipeline=resource.pipeline.nodes, tasker=self)
        self._screenshot: Optional[np.ndarray] = None
        self._screenshot_time = 0.0
        self._screenshot_seq = 0
        self._listeners: Dict[str, List[Callable]] = {}
        self._scale = (1.0, 1.0)

    # -- 事件 ---------------------------------------------------------------
    def on(self, event: str, callback: Callable) -> None:
        self._listeners.setdefault(event, []).append(callback)

    def _emit(self, event: str, payload: Any) -> None:
        for callback in self._listeners.get(event, []):
            try:
                callback(payload)
            except Exception as exc:
                logger.warning(f"事件回调异常({event})：{exc}")

    # -- 状态 ---------------------------------------------------------------
    @property
    def scale(self) -> Tuple[float, float]:
        return self._scale

    def request_stop(self) -> None:
        self._stop_requested = True

    def post_task(self, entry: str, params: Optional[Dict[str, Any]] = None) -> bool:
        if entry not in self.resource.pipeline:
            logger.error(f"入口节点不存在：{entry}")
            return False
        self._queue.append(entry)
        if params:
            self._ctx.data.setdefault("task_params", {}).update(params)
        return True

    def set_data(self, key: str, value: Any) -> None:
        """给任务上下文塞数据（任务实现通过 ctx.data 读取）。"""
        self._ctx.data[key] = value

    # -- 截图 ---------------------------------------------------------------
    def refresh_screenshot(self, force: bool = True) -> Optional[np.ndarray]:
        """抓取设备截图并缩放到参考分辨率。"""
        if not force and self._screenshot is not None and time.time() - self._screenshot_time < 0.4:
            return self._screenshot
        raw = self.controller.screencap()
        if raw is None:
            return None
        ref_w, ref_h = self.resource.reference_resolution
        h, w = raw.shape[:2]
        self._scale = (w / ref_w, h / ref_h)
        image = cv2.resize(raw, (ref_w, ref_h), interpolation=cv2.INTER_AREA)
        self._screenshot = image
        self._screenshot_time = time.time()
        self._screenshot_seq += 1
        return image

    def push_screenshot(self) -> None:
        """把当前截图推送给界面（缩略图）。"""
        image = self.refresh_screenshot()
        if image is None:
            return
        self._emit("screenshot", {"seq": self._screenshot_seq, "image": image})

    # -- 运行 ---------------------------------------------------------------
    def run(self) -> str:
        self._stop_requested = False
        self.status = TaskStatus.RUNNING
        self._emit("status", self.status)
        results: List[str] = []
        try:
            while self._queue:
                if self._stop_requested:
                    break
                entry = self._queue.pop(0)
                self.current_task = entry
                logger.info(f"▶ 开始任务：{entry}")
                self._emit("task_start", entry)
                result = self._run_pipeline(entry)
                results.append(result)
                self._emit("task_end", {"task": entry, "result": result})
                if result == TaskStatus.FAILED:
                    logger.error(f"✖ 任务失败：{entry}")
                elif result == TaskStatus.SUCCESS:
                    logger.info(f"✔ 任务完成：{entry}")
                if self._stop_requested:
                    break
        finally:
            self.current_task = None
            if self._stop_requested:
                self.status = TaskStatus.STOPPED
            elif results and results[-1] == TaskStatus.FAILED:
                self.status = TaskStatus.FAILED
            else:
                self.status = TaskStatus.SUCCESS
            self._emit("status", self.status)
        return self.status

    def _run_pipeline(self, entry: str) -> str:
        """执行一条流水线。

        语义与 MaaFramework 的 PipelineTask 一致：
        入口节点本身是第一个候选，命中后执行其动作，再扫描它的 ``next``；
        ``next`` 全部未命中则转入当前节点的 ``on_error``。
        """
        node = entry
        candidates = [{"node": entry, "jump_back": False}]
        error_handling = False
        jumpback_stack: List[str] = []
        guard = 0
        max_steps = 20000

        while candidates:
            guard += 1
            if guard > max_steps:
                logger.error("流水线执行步数过多，疑似死循环")
                return TaskStatus.FAILED
            if self._stop_requested:
                return TaskStatus.STOPPED

            detail = self._run_next(candidates, node)

            if detail is None:
                # 一个候选都没命中
                if error_handling:
                    logger.error(f"错误处理失败（节点 {node}）")
                    return TaskStatus.FAILED
                logger.warning(f"节点 {node} 等待超时，转入 on_error")
                error_handling = True
                candidates = self._resolve_candidates(node, "on_error")
                continue

            hit_name, completed, jump_back = detail
            error_handling = False
            pre_node_name = node
            node = hit_name

            if jump_back:
                jumpback_stack.append(pre_node_name)

            if completed:
                candidates = self._resolve_candidates(node, "next")
            else:
                logger.warning(f"节点 {node} 动作执行失败，转入 on_error")
                error_handling = True
                candidates = self._resolve_candidates(node, "on_error")

            if not candidates and not error_handling and jumpback_stack:
                node = jumpback_stack.pop()
                candidates = self._resolve_candidates(node, "next")

        if error_handling:
            return TaskStatus.FAILED
        return TaskStatus.SUCCESS

    def _resolve_candidates(self, node_name: str, key: str) -> List[Dict[str, Any]]:
        node = self.resource.pipeline.get(node_name) or {}
        raw = self.resource.pipeline.resolve_list(node, key)
        result: List[Dict[str, Any]] = []
        for item in raw:
            name = item["node"]
            if name.startswith("[Anchor]"):
                anchor_name = name[len("[Anchor]") :]
                target = self._ctx.get_anchor(anchor_name)
                if not target:
                    continue
                name = target
            if name not in self.resource.pipeline:
                continue
            target_node = self.resource.pipeline[name]
            if not target_node.get("enabled", True):
                continue
            if self._ctx.count(name) >= int(target_node.get("max_hit", 1 << 30)):
                continue
            result.append({**item, "node": name})
        return result

    def _run_next(
        self, candidates: List[Dict[str, Any]], pretask_name: str
    ) -> Optional[Tuple[str, bool, bool]]:
        """顺序识别候选列表，命中第一个就执行它的动作。

        返回 (命中节点名, 动作是否成功, 是否需要回跳)；全部未命中返回 None。
        """
        pretask = self.resource.pipeline.get(pretask_name) or {}
        timeout = int(pretask.get("timeout", 20000))
        rate_limit = int(pretask.get("rate_limit", self.resource.config.get("rate_limit", 500)))
        deadline = time.time() + (timeout / 1000.0 if timeout >= 0 else 10 ** 6)

        while True:
            image = self.refresh_screenshot()
            if image is None:
                time.sleep(0.5)
                continue
            for item in candidates:
                name = item["node"]
                target_node = self.resource.pipeline[name]
                self._ctx.task_detail = {**target_node, "name": name}
                recognizer = self.resource.build_recognition(name, self._ctx)
                if recognizer is None:
                    continue
                try:
                    hits = recognizer.run(image)
                except Exception as exc:
                    logger.error(f"节点 {name} 识别异常：{exc}")
                    hits = []

                if target_node.get("inverse"):
                    # 反转：识别到当作没识别到，没识别到当作识别到（区域取自身 roi）
                    if hits:
                        continue
                    hits = [HitResult(box=self._inverse_box(target_node, image), score=1.0, detail="inverse")]

                if not hits:
                    continue

                self._ctx.bump(name)
                self._ctx.set_hits(name, hits)
                self._emit("recognition", {"node": name, "hits": [h.detail for h in hits[:3]]})
                completed = self._run_action(target_node, name)
                return name, completed, bool(item.get("jump_back"))

            if time.time() >= deadline:
                return None
            time.sleep(min(max(rate_limit, 0), 1000) / 1000.0)

    @staticmethod
    def _inverse_box(node: Dict[str, Any], image) -> Box:
        roi = node.get("roi")
        if isinstance(roi, (list, tuple)) and len(roi) == 4:
            return (int(roi[0]), int(roi[1]), int(roi[2]), int(roi[3]))
        h, w = image.shape[:2]
        return (0, 0, w, h)

    def _run_action(self, node: Dict[str, Any], node_name: str) -> bool:
        self._ctx.task_detail = {**node, "name": node_name}

        pre_freezes = node.get("pre_wait_freezes", 0)
        if pre_freezes:
            self._wait_freezes(int(pre_freezes))
        pre_delay = int(node.get("pre_delay", 200))
        if pre_delay:
            time.sleep(pre_delay / 1000.0)

        repeat = int(node.get("repeat", 1))
        repeat_delay = int(node.get("repeat_delay", 0))
        ok = True
        for i in range(max(1, repeat)):
            action = self.resource.build_action(node, self._ctx)
            if action is None:
                return False
            try:
                ok = action.run()
            except Exception as exc:
                logger.error(f"节点 {node_name} 动作异常：{exc}")
                ok = False
            if i + 1 < repeat:
                if node.get("repeat_wait_freezes"):
                    self._wait_freezes(int(node["repeat_wait_freezes"]))
                if repeat_delay:
                    time.sleep(repeat_delay / 1000.0)

        post_freezes = node.get("post_wait_freezes", 0)
        if post_freezes:
            self._wait_freezes(int(post_freezes))
        post_delay = int(node.get("post_delay", 300))
        if post_delay:
            time.sleep(post_delay / 1000.0)
        return ok

    def _wait_freezes(self, duration_ms: int, threshold: float = 0.6) -> None:
        """等待画面静止。"""
        deadline = time.time() + duration_ms / 1000.0
        previous = self.refresh_screenshot()
        stable_since = time.time()
        while time.time() < deadline:
            time.sleep(0.15)
            current = self.refresh_screenshot()
            if current is None or previous is None:
                break
            diff = float(np.mean(cv2.absdiff(current, previous))) / 255.0
            if diff < threshold:
                if time.time() - stable_since >= 0.25:
                    return
            else:
                stable_since = time.time()
            previous = current
