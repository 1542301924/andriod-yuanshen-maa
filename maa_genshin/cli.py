"""命令行入口。"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .core.logger import logger
from .core.resource import Resource
from .core.tasker import Tasker
from .device.adb import AdbController
from .tasks import registry as task_registry

ROOT = Path(__file__).resolve().parent  # 包目录，resources/ 在其下

ENTRY_MAP = {
    "daily_reward": "Task_DailyReward",
    "commission": "Task_Commission",
    "expedition": "Task_Expedition",
    "leyline": "Task_Leyline",
    "domain": "Task_Domain",
    "crafting": "Task_Crafting",
    "daily": "Task_Daily",
}


def _load(root: Path):
    resource = Resource(root)
    task_registry.register(resource)
    return resource


def cmd_web(args) -> int:
    from .web.server import run_server

    run_server(args.root, host=args.host, port=args.port)
    return 0


def cmd_doctor(args) -> int:
    from .core.recognition import OCR

    print("== 环境自检 ==")
    resource = _load(args.root)
    print(f"项目目录      : {args.root}")
    print(f"Python        : {sys.version.split()[0]}")
    print(f"流水线节点    : {len(resource.pipeline.names())}")
    print(f"模板文件      : {len(resource.list_templates())}")
    print(f"布局项目      : {len(resource.layout_entries())}")

    try:
        import cv2  # noqa: F401
        print(f"OpenCV        : {cv2.__version__}")
    except ImportError:
        print("OpenCV        : 未安装（pip install opencv-python-headless）")

    try:
        import flask  # noqa: F401
        print(f"Flask         : {flask.__version__}")
    except ImportError:
        print("Flask         : 未安装（pip install flask）")

    print(f"OCR 引擎      : {'可用' if OCR.engine() else '不可用（可选装 rapidocr-onnxruntime）'}")

    controller = AdbController(
        serial=resource.config.get("device", ""),
        adb_path=resource.config.get("adb_path", ""),
    )
    print(f"adb 路径      : {controller.adb_path} ({'存在' if controller.available else '未找到'})")
    devices = controller.list_devices()
    print(f"已连接设备    : {', '.join(devices) if devices else '无'}")
    if devices and not resource.config.get("device"):
        resource.config["device"] = devices[0]
        resource.save_config()
        print(f"已自动选择设备: {devices[0]}")
    return 0


def cmd_tasks(args) -> int:
    for item in task_registry.task_list():
        print(f"{item['key']:<14} {item['title']}  —  {item['desc']}")
    return 0


def cmd_run(args) -> int:
    resource = _load(args.root)
    controller = AdbController(
        serial=args.serial or resource.config.get("device", ""),
        adb_path=args.adb_path or resource.config.get("adb_path", ""),
    )
    if not controller.connect():
        print("设备连接失败", file=sys.stderr)
        return 2
    tasker = Tasker(resource, controller)
    tasker._ctx.data["selected_tasks"] = args.only or []
    entry = ENTRY_MAP.get(args.task)
    if entry is None:
        print(f"未知任务：{args.task}", file=sys.stderr)
        return 2
    tasker.post_task(entry)
    status = tasker.run()
    print(f"任务结束：{status}")
    return 0 if status == "success" else 1


def cmd_layout(args) -> int:
    resource = _load(args.root)
    print(json.dumps(resource.layout, ensure_ascii=False, indent=2))
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="maa-genshin", description="本地运行的原神日常清理工具")
    parser.add_argument("--root", default=str(ROOT), help="项目根目录")
    sub = parser.add_subparsers(dest="command")

    web = sub.add_parser("web", help="启动本地网页面板（默认）")
    web.add_argument("--host", default="127.0.0.1")
    web.add_argument("--port", type=int, default=5173)
    web.set_defaults(func=cmd_web)

    doctor = sub.add_parser("doctor", help="环境自检")
    doctor.set_defaults(func=cmd_doctor)

    tasks = sub.add_parser("tasks", help="列出所有日常项目")
    tasks.set_defaults(func=cmd_tasks)

    run = sub.add_parser("run", help="直接执行某个日常")
    run.add_argument("task", help="任务 key（见 tasks 子命令）")
    run.add_argument("--serial", default="", help="设备序列号")
    run.add_argument("--adb-path", default="", help="adb 可执行文件路径")
    run.add_argument("--only", nargs="*", default=None, help="daily 流程里要执行的子任务")
    run.set_defaults(func=cmd_run)

    layout = sub.add_parser("layout", help="打印当前布局表")
    layout.set_defaults(func=cmd_layout)

    return parser


def main(argv=None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if not getattr(args, "func", None):
        args = parser.parse_args(["web"] + (argv or []))
    logger.set_level("info")
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
