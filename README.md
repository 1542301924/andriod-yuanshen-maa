# Maa 原神助手（Android）

本地运行的原神日常自动化工具，架构参考 [MaaFramework](https://github.com/MaaXYZ/MaaFramework)。
当前版本聚焦**每日委托**。

## 下载

Releases 页（[v0.1.0](https://github.com/1542301924/andriod-yuanshen-maa/releases/tag/v0.1.0)）：

| 文件 | 大小 | 说明 |
|---|---|---|
| `maa-genshin-v0.1.0-arm64-v8a.apk` | 56MB | 真我 GT Neo5 用这个 |
| `maa-genshin-v0.1.0-universal.apk` | 218MB | 通用 |

## 使用

1. 安装并启动 **Shizuku** 或 **Sui**（Android 16 推荐 Sui）
2. 安装 APK，打开后点「授权 Shizuku」→ 允许
3. 点「模板采集」采集界面模板（默认只显示每日委托必需的 27 项）
4. 进游戏打开委托界面，回 App 点「开始」

采集流程：先把游戏界面摆到目标位置 → 切回 App → 点「截取游戏画面」（App 会自动切回游戏截图再切回来）→ 框选 → 选模板名 → 保存。

## 技术要点

- **控制通道**：Shizuku / Sui，通过 AIDL 拿 shell 权限后直接执行 `screencap -p` / `input tap` / `input swipe` / `am start`，与 MaaFramework 的 ADB 控制器同构
- **流水线协议**：与 MaaFramework 的 Pipeline JSON 完全兼容（v1 平铺 / v2 `{type, param}` 双支持），`next` / `on_error` / `jump_back` / `[Anchor]` / `max_hit` / `inverse` / `repeat` 等语义与 `PipelineTask.cpp` 对齐
- **OCR**：PP-OCRv3 检测 + 方向分类 + CRNN/CTC（ONNX Runtime Android）。预处理与后处理参数对齐 RapidOCR 1.2.3，已逐位验证：字符表 6625 类完全一致，文本与置信度在小数点后 10 位相同
- **找图**：OpenCV 4.10 模板匹配，纯色模板自动降级为平方差，避免 CCOEFF 满屏误命中
- **分辨率**：参考分辨率取设备原生分辨率（真我 GT Neo5 = 2414×1080），模板 1:1 像素匹配，不做缩放

## 目录结构

```
android/
  app/src/main/
    java/com/maa/genshin/
      core/     Controller(Shizuku) / Pipeline / Recognition / Action / Tasker / OcrEngine / Resource
      tasks/    Menus / Combat / Commission / TaskHelper / Registry
      service/  AutomationService(前台服务) / FloatingPanel(悬浮窗)
      ui/       CaptureActivity(模板采集) / SelectionImageView
    assets/
      pipeline/  流水线定义（JSON，协议同 MaaFramework）
      ocr/       PP-OCRv3 三个 onnx 模型 + 字典
      layout.json 比例坐标表
```

## 构建

```bash
export JAVA_HOME=/root/.local/share/mise/installs/java/17.0.21.1+2
export ANDROID_HOME=/opt/android-sdk
cd android && gradle :app:assembleRelease
```

产物在 `app/build/outputs/apk/release/`，按 ABI 拆分。签名密钥不入库（见 `.gitignore`）。
