# RH 实时股价悬浮窗（Android 版）

参考 Windows 桌面版 `robinhood_widget.py` 移植的安卓原生悬浮球 / 迷你矩形悬浮窗 App。

## 功能特点
- **悬浮在任何 App 上方**：使用 Android `SYSTEM_ALERT_WINDOW` 权限 + 前台服务，刷微信、看视频、看网页时都能实时看股价。
- **双形态切换**：
  - **小矩形矩阵框**：显示代码（如 `SOXL`）、交易时段（盘前/盘中/盘后/夜盘/休市）、实时价、涨跌额/涨跌幅、买一/卖一价与更新时间。
  - **迷你悬浮球**：点击矩形右上角 `●` 缩成极小悬浮球（仅显示代码和价格），点击悬浮球可随时展开。
- **悬浮窗内直接换股票**：点击 `⇄` 或股票代码，可直接在当前屏幕上方输入新代码（如 `NVDA`、`TSLA`、`TQQQ`）或点自选标签切换，无需切回主界面。
- **无需登录 / 无需 API Key**：直接沿用 Robinhood 公开 `24_5` 报价接口，并在夜盘自动结合 Yahoo Finance 与 Robinhood 5 分钟 K 线择优取值。

## 如何打包成 APK 安装到手机

### 方法 1：GitHub Actions 云端自动打包（推荐，本机无需安装 Android Studio）
1. 将本目录推送到你的 GitHub 仓库（任意私有或公开仓库均可）。
2. 在 GitHub 仓库页面点 **Actions** -> **Build Android APK** -> **Run workflow**（或 push 后自动触发）。
3. 构建完成后，在页面底部的 **Artifacts** 下载 `RobinhoodFloatWidget-debug-apk`，解压得到 `app-debug.apk` 发送到手机安装即可。

### 方法 2：本地 Android Studio 打包
1. 用 **Android Studio** 打开本目录 `RobinhoodFloatWidget`。
2. 等待 Gradle Sync 完成。
3. 菜单栏点击 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**，或直接连接手机点击 **Run**。

## 手机首次使用
1. 打开 **RH 悬浮球** App。
2. 点击 **前往开启“显示在其他应用上层”权限** 并允许。
3. 点击 **启动悬浮窗**，即可切到其他 App 使用。
