"""日常编排：按顺序执行各项日常。"""

from __future__ import annotations

from typing import List

from ..core.context import TaskContext
from ..core.logger import logger
from . import commission, crafting, daily_reward, domain, expedition, leyline

# 顺序：先领奖励，再做委托，最后刷体力
ORDER = (
    ("daily_reward", daily_reward.run),
    ("commission", commission.run),
    ("expedition", expedition.run),
    ("leyline", leyline.run),
    ("domain", domain.run),
    ("crafting", crafting.run),
)


def run(ctx: TaskContext) -> bool:
    selected: List[str] = ctx.data.get("selected_tasks") or [name for name, _ in ORDER]
    logger.info(f"日常流程开始，依次执行：{'、'.join(selected)}")

    results = {}
    for name, func in ORDER:
        if name not in selected:
            continue
        if ctx.tasker and getattr(ctx.tasker, "_stop_requested", False):
            logger.info("收到停止指令，结束日常流程")
            break
        logger.info(f"——— 开始：{name} ———")
        try:
            ok = func(ctx)
        except Exception as exc:
            logger.error(f"任务 {name} 执行异常：{exc}")
            ok = False
        results[name] = ok
        logger.info(f"——— 结束：{name}（{'成功' if ok else '失败/跳过'}）———")

    logger.info("日常流程结束：" + "，".join(f"{k}={'成功' if v else '失败'}" for k, v in results.items()))
    return all(results.values()) if results else False
