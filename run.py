#!/usr/bin/env python3
"""启动本地网页面板。

用法::

    python run.py            # 启动面板
    python run.py doctor     # 环境自检
    python run.py tasks      # 列出日常项目
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from maa_genshin.cli import main  # noqa: E402

if __name__ == "__main__":
    raise SystemExit(main())
