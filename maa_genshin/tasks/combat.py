"""战斗自动化：自动攻击、元素爆发、切人、跳过对话。"""

from __future__ import annotations

import time
from typing import Sequence, Tuple

from ..core.logger import logger
from .base import TaskHelper

# 默认的按键位置（比例），优先用校准后的布局表
DEFAULT_ATTACK = (0.925, 0.780)
DEFAULT_SKILL = (0.855, 0.700)
DEFAULT_BURST = (0.925, 0.610)
DEFAULT_ULT_CENTER = (0.875, 0.700)


def _layout_point(helper: TaskHelper, name: str, fallback: Sequence[float]) -> Tuple[float, float]:
    box = helper.resource.layout_box(name)
    if box is None:
        return float(fallback[0]), float(fallback[1])
    ref_w, ref_h = helper.resource.reference_resolution
    return box[0] / ref_w, box[1] / ref_h


def _press(helper: TaskHelper, ratio: Tuple[float, float], duration: int = 120) -> None:
    image = helper.screenshot()
    if image is None:
        return
    h, w = image.shape[:2]
    dx, dy = helper._to_device(int(ratio[0] * w), int(ratio[1] * h))
    if duration <= 200:
        helper.controller.click(dx, dy)
    else:
        helper.controller.swipe(dx, dy, dx, dy, duration)


def skip_dialogue(helper: TaskHelper, rounds: int = 6) -> None:
    """点击对话/动画跳过。"""
    for _ in range(rounds):
        if helper.click_template("btn_skip", timeout=0, required=False):
            helper.sleep(0.5)
        elif helper.click_template("btn_dialogue_next", timeout=0, required=False):
            helper.sleep(0.4)
        else:
            break


def auto_battle(
    helper: TaskHelper,
    timeout: float = 300.0,
    done_templates: Sequence[str] = ("combat_settle", "commission_done", "battle_reward"),
    check_interval: float = 1.5,
) -> bool:
    """自动战斗，直到出现结束标志或超时。

    策略：持续普通攻击 → 定期放元素爆发 → 定期切人 → 定期跳过对话。
    """
    attack = _layout_point(helper, "btn_attack", DEFAULT_ATTACK)
    skill = _layout_point(helper, "btn_skill", DEFAULT_SKILL)
    burst = _layout_point(helper, "btn_burst", DEFAULT_BURST)

    deadline = time.time() + timeout
    last_switch = 0.0
    last_burst = 0.0
    logger.info("进入自动战斗")

    while time.time() < deadline:
        if helper.stop_requested():
            return False

        for template in done_templates:
            if helper.exists(template):
                logger.info(f"检测到结束标志：{template}")
                return True

        now = time.time()
        if now - last_burst > 6:
            last_burst = now
            if helper.exists("burst_ready"):
                _press(helper, burst)
        if now - last_switch > 9:
            last_switch = now
            if helper.exists("char_switch_ready"):
                helper.click_template("char_switch_ready", timeout=0, required=False)

        _press(helper, skill)
        _press(helper, attack, duration=900)
        helper.sleep(0.2)
        skip_dialogue(helper, rounds=1)

    logger.warning("自动战斗超时")
    return False


def wait_battle_end(helper: TaskHelper, timeout: float = 600.0) -> bool:
    """等待战斗结束（结算画面出现）。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if helper.stop_requested():
            return False
        if helper.exists("combat_settle"):
            return True
        helper.sleep(1.0)
    return False


def claim_rewards(helper: TaskHelper, rounds: int = 5) -> bool:
    """点击结算/奖励弹窗，把奖励收下。"""
    claimed = False
    for _ in range(rounds):
        if helper.click_template("btn_reward_confirm", timeout=0, required=False):
            claimed = True
            helper.sleep(0.8)
        elif helper.click_template("btn_domain_settle", timeout=0, required=False):
            claimed = True
            helper.sleep(0.8)
        elif helper.click_template("btn_claim_all", timeout=0, required=False):
            claimed = True
            helper.sleep(0.8)
        else:
            break
    return claimed
