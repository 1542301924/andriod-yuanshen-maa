"""框架冒烟测试：用一个假设备验证流水线、找图与点击。"""

from __future__ import annotations

import json
import shutil
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np

from maa_genshin.core.controller import Controller
from maa_genshin.core.resource import Resource
from maa_genshin.core.tasker import TaskStatus, Tasker


class FakeController(Controller):
    """模拟一台安卓设备：返回固定画面并记录点击。"""

    def __init__(self, image: np.ndarray) -> None:
        self.image = image
        self.clicks: list = []
        self.swipes: list = []

    def connect(self) -> bool:
        return True

    def disconnect(self) -> None:
        pass

    def screencap(self):
        return self.image

    def click(self, x: int, y: int) -> bool:
        self.clicks.append((x, y))
        return True

    def swipe(self, x1, y1, x2, y2, duration=200) -> bool:
        self.swipes.append((x1, y1, x2, y2))
        return True

    def long_press(self, x: int, y: int, duration: int = 1000) -> bool:
        return self.swipe(x, y, x, y, duration)

    def screen_size(self):
        return self.image.shape[1], self.image.shape[0]


def build_resource(tmp: Path, pipeline: dict, image_dir: Path) -> Resource:
    resource_dir = tmp / "resources"
    (resource_dir / "pipeline").mkdir(parents=True, exist_ok=True)
    (resource_dir / "image").mkdir(parents=True, exist_ok=True)
    (resource_dir / "config.json").write_text(
        json.dumps({"reference_resolution": [1920, 1080], "rate_limit": 0}), encoding="utf-8"
    )
    (resource_dir / "genshin_layout.json").write_text(
        json.dumps({"points": {"btn_test": [0.5, 0.5]}, "rois": {}}), encoding="utf-8"
    )
    (resource_dir / "pipeline" / "test.json").write_text(json.dumps(pipeline), encoding="utf-8")
    for src in image_dir.glob("*"):
        shutil.copy(src, resource_dir / "image" / src.name)
    return Resource(tmp)


class FrameworkTest(unittest.TestCase):
    def test_resource_loads_pipeline_and_layout(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            resource = build_resource(
                tmp,
                {"A": {"recognition": "DirectHit", "action": "DoNothing", "next": []}},
                Path(tempfile.mkdtemp()),
            )
            self.assertIn("A", resource.pipeline)
            box = resource.layout_box("btn_test")
            self.assertEqual(box[:2], (960, 540))
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def test_template_match_then_click(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            # 造一张带纹理的画面和对应模板
            rng = np.random.default_rng(7)
            canvas = np.full((1080, 1920, 3), 30, dtype=np.uint8)
            patch = rng.integers(0, 255, size=(80, 100, 3), dtype=np.uint8)
            canvas[300:380, 1400:1500] = patch
            template = patch.copy()

            image_dir = Path(tempfile.mkdtemp())
            cv2.imwrite(str(image_dir / "btn.png"), template)

            pipeline = {
                "Start": {"recognition": "DirectHit", "action": "DoNothing", "next": ["Hit"]},
                "Hit": {
                    "recognition": {
                        "type": "TemplateMatch",
                        "param": {"template": "btn.png", "threshold": 0.9},
                    },
                    "action": {"type": "Click"},
                    "next": [],
                },
            }
            resource = build_resource(tmp, pipeline, image_dir)
            controller = FakeController(canvas)
            tasker = Tasker(resource, controller)
            tasker.post_task("Start")
            status = tasker.run()

            self.assertEqual(status, TaskStatus.SUCCESS)
            self.assertEqual(len(controller.clicks), 1)
            x, y = controller.clicks[0]
            self.assertTrue(1400 <= x <= 1500, f"x={x} 不在模板范围内")
            self.assertTrue(300 <= y <= 380, f"y={y} 不在模板范围内")
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def test_flat_template_falls_back_to_squared_difference(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            canvas = np.full((1080, 1920, 3), 30, dtype=np.uint8)
            canvas[300:380, 1400:1500] = (20, 200, 240)
            template = canvas[300:380, 1400:1500].copy()

            image_dir = Path(tempfile.mkdtemp())
            cv2.imwrite(str(image_dir / "btn.png"), template)

            pipeline = {
                "Start": {
                    "recognition": {
                        "type": "TemplateMatch",
                        "param": {"template": "btn.png", "threshold": 0.9},
                    },
                    "action": {"type": "Click"},
                    "next": [],
                }
            }
            resource = build_resource(tmp, pipeline, image_dir)
            controller = FakeController(canvas)
            tasker = Tasker(resource, controller)
            tasker.post_task("Start")
            tasker.run()

            self.assertEqual(len(controller.clicks), 1)
            x, y = controller.clicks[0]
            self.assertTrue(1400 <= x <= 1500, f"x={x} 不在模板范围内")
            self.assertTrue(300 <= y <= 380, f"y={y} 不在模板范围内")
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def test_relative_node_clicks_layout_point(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            pipeline = {
                "Start": {
                    "recognition": {
                        "type": "Relative",
                        "param": {"rect": [0.25, 0.5, 0.1, 0.1]},
                    },
                    "action": {"type": "Click"},
                    "next": [],
                }
            }
            resource = build_resource(tmp, pipeline, Path(tempfile.mkdtemp()))
            controller = FakeController(np.zeros((1080, 1920, 3), dtype=np.uint8))
            tasker = Tasker(resource, controller)
            tasker.post_task("Start")
            tasker.run()

            self.assertEqual(len(controller.clicks), 1)
            x, y = controller.clicks[0]
            self.assertTrue(480 <= x <= 672, f"x={x} 不在目标区域内")
            self.assertTrue(540 <= y <= 648, f"y={y} 不在目标区域内")
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def test_branch_skips_when_template_absent(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            pipeline = {
                "Start": {"recognition": "DirectHit", "action": "DoNothing", "next": ["Optional", "Main"]},
                "Optional": {
                    "recognition": {
                        "type": "TemplateMatch",
                        "param": {"template": "missing.png", "threshold": 0.9},
                    },
                    "action": {"type": "Click"},
                    "next": [],
                },
                "Main": {
                    "recognition": "DirectHit",
                    "action": {"type": "DoNothing"},
                    "next": [],
                },
            }
            resource = build_resource(tmp, pipeline, Path(tempfile.mkdtemp()))
            controller = FakeController(np.zeros((1080, 1920, 3), dtype=np.uint8))
            tasker = Tasker(resource, controller)
            tasker.post_task("Start")
            status = tasker.run()
            self.assertEqual(status, TaskStatus.SUCCESS)
            self.assertEqual(controller.clicks, [])
        finally:
            shutil.rmtree(tmp, ignore_errors=True)


class TaskWiringTest(unittest.TestCase):
    """校验「流水线节点 → 自定义动作 → 原神任务」的接线。"""

    def test_entry_node_runs_registered_task(self):
        from maa_genshin.core.resource import Resource as RealResource
        from maa_genshin.tasks import registry as task_registry

        root = Path(__file__).resolve().parent.parent / "maa_genshin"
        resource = RealResource(root)
        task_registry.register(resource)

        called = {}
        original = resource.custom_actions["task_commission"]

        def spy(ctx, params=None):
            called["hit"] = True
            return original(ctx)

        resource.custom_actions["task_commission"] = spy

        controller = FakeController(np.zeros((1080, 1920, 3), dtype=np.uint8))
        tasker = Tasker(resource, controller)
        self.assertTrue(tasker.post_task("Task_Commission"))
        tasker.run()

        self.assertIn("hit", called)
        self.assertIn("Task_Commission", resource.pipeline)


if __name__ == "__main__":
    unittest.main()
