"""任务注册表：把各项日常挂到资源与流水线上。"""

from __future__ import annotations

from typing import Callable, Dict

from ..core.context import TaskContext
from ..core.logger import logger
from . import commission, crafting, daily, daily_reward, domain, expedition, leyline

# key -> (显示名, 说明, 执行函数, 是否默认勾选)
TASKS: Dict[str, dict] = {
    "daily_reward": {
        "title": "每日奖励",
        "desc": "进入活动一览领取每日登录奖励与可领取活动奖励",
        "func": daily_reward.run,
        "default": True,
    },
    "commission": {
        "title": "每日委托",
        "desc": "接取并完成 4 条每日委托，自动战斗后领取奖励",
        "func": commission.run,
        "default": True,
    },
    "expedition": {
        "title": "探索派遣",
        "desc": "在冒险之证中派遣角色并领取已有收益",
        "func": expedition.run,
        "default": True,
    },
    "leyline": {
        "title": "地脉花",
        "desc": "大地图定位地脉，挑战并领取岩/物/盐产出",
        "func": leyline.run,
        "default": True,
    },
    "domain": {
        "title": "秘境刷树脂",
        "desc": "进入秘境消耗原粹树脂，开启自动战斗并结算",
        "func": domain.run,
        "default": True,
    },
    "crafting": {
        "title": "合成台",
        "desc": "打开合成台合成材料、兑换摩拉",
        "func": crafting.run,
        "default": False,
    },
    "daily": {
        "title": "日常全流程",
        "desc": "按顺序执行上面勾选的日常项目",
        "func": daily.run,
        "default": False,
    },
}


def register(resource) -> None:
    """把任务注册成资源里的自定义动作，供流水线节点调用。"""
    for key, item in TASKS.items():
        func: Callable[[TaskContext], bool] = item["func"]

        def make(fn: Callable[[TaskContext], bool]):
            def wrapper(ctx: TaskContext) -> bool:
                return fn(ctx)

            return wrapper

        resource.custom_actions[f"task_{key}"] = make(func)


def task_list() -> list:
    """给界面用的任务清单。"""
    return [
        {
            "key": key,
            "title": item["title"],
            "desc": item["desc"],
            "default": item["default"],
        }
        for key, item in TASKS.items()
    ]
