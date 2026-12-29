<div align="center">

<img src="https://github.com/user-attachments/assets/dc034ec0-90cf-4371-9ab0-132ca2527b32" width="120" height="120" style="border-radius: 24px;" alt="HyperIsland Icon"/>

# HyperIsland-iOS

**基于 [1812z/HyperIsland](https://github.com/1812z/HyperIsland) 的澎湃 OS3/4 仿 iOS 灵动岛深度定制分支（GPL-3.0）**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-orange?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%2013%2B-green?style=flat-square&logo=android)](https://android.com)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed%20%2F%20Vector-blueviolet?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![HyperOS](https://img.shields.io/badge/ROM-澎湃OS3%2F4-orange?style=flat-square)](https://hyperos.mi.com)
[![Build](https://img.shields.io/badge/Build-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin)](https://developer.android.com/compose)

</div>

---

> **开源声明（GPL-3.0）**：本项目是基于上游开源项目 [**1812z/HyperIsland**](https://github.com/1812z/HyperIsland)（GPL-3.0）于 `2026-12-27` 修改发布的社区分支。保留全部上游开源许可证与第三方声明，完全免费开源；如需支持原作者开发，请前往 [1812z/HyperIsland](https://github.com/1812z/HyperIsland)。

---

## ✨ 社区版新增与增强特性

在完整保留上游 **HyperIsland** 超级岛 / 焦点通知 / 下载管理器 / 玻璃材质 / 常驻岛 / AI 摘要 / Toast 拦截等核心能力的基础上，本分支重点增强了仿 iOS 观感与实用拓展：

- **一键仿 iOS 预设 & 材质可读性强化**：内置 **纯黑灵动岛（iOS Pure Black）** 与 **液态玻璃（iOS Liquid Glass）** 两套开箱即用预设（纯黑预设在小岛/大岛采用零模糊原生渲染、展开态采用 `blur=0` + `#000000` 100% 不透明覆盖，既防止澎湃 OS4 原生展开玻璃 `EXPANDED_GLASS_TOKEN` 在高亮度/浅色背景下发灰变透明，又不向 `SurfaceFlinger` 提交活跃 `blurRegions`、全程维持 `100% DEVICE` 硬件叠加；液态玻璃采用 `#101014 @ 60%` 深色混合底 + 柔光细边，白底白字对比度约 `4.94:1`，支持旧默认静默无损迁移且不覆盖用户自定义配置）；材质页内置混合不透明度滑杆、低对比度提醒与黑/白/彩三背景实时预览，并默认关闭 Duo 常驻岛避免与状态栏信息重复。
- **仿 iOS 丝滑圆角与轮廓同步（`SmoothIslandMath`）**：支持 `0 ~ 1.5` 平滑曲率，背景绘制与 `ViewOutlineProvider` 轮廓裁剪共享同一套过渡斜坡与路径缓存；在澎湃 OS4 展开态自动保留原生硬件平滑 `RoundRect` 轮廓，彻底消除自定义 `Path` 裁切 `PassBlur`/阴影导致的四角白色方框。
- **双内容常驻岛（Duo Mode）**：左侧实时时间 + 右侧电量与电量环图标（低电量 <10% 自动红环警示、充电绿环），支持按纯黑/浅色玻璃背景与 `follow_background` / `follow_status_bar` 智能适配对比度，并内置单槽位图标缓存零轮询 GC。
- **热点岛拓展（`HotspotIslandHook`）**：实时显示连接设备数（优先 `WifiManager.SoftApCallback` 并兼容双频并发热点）与热点共享接口网速/流量（仅统计 `ap0 / swlan0 / wlan1 / wlan2 / softap0 / ap_br_wlan*`，避免整机流量误导，支持无设备隐藏与图标配色；流量采样运行于独立后台线程，息屏期间自动 0 轮询休眠、亮屏即时恢复）。
- **状态栏自定义与边框样式**：支持状态栏图标隐藏/缩放/水平偏移，以及超级岛描边风格、线宽、透明度与三岛自动平衡补位。
- **配置安全加固与只读诊断自检**：全量白名单与严格 JSON 校验（`ConfigGuard` 阻止私密键与服务端点 URL 被预设/备份写入、2MB 流式上限与原子回滚）、下载控制广播 256-bit 令牌 + `RECEIVER_NOT_EXPORTED`、录屏控制升级 `signature` 权限 + UID 校验、Home Assistant TLS 主机名校验与单主机 SHA-256 指纹锁定（TOFU）；调试工具内新增只读「诊断自检」页与多种测试岛。
- **纯净零遥测与稳定性修复**：彻底移除第三方 Aptabase 遥测 SDK；修复澎湃 OS4 液态玻璃返回/窗口切换闪屏与半透明背景色偏、液态玻璃共享息屏广播门控（息屏自动停截屏与陀螺仪）、AI 通知摘要异步更新不阻塞原通知、`ConfigManager` 指数退避与 `USER_UNLOCKED` 自动重载、懒加载 Hook 开关免重启生效与完整回归单测。

---

## 📦 安装与迁移说明

1. **包名与签名**：本分支保留 `io.github.hyperisland` 包名以便与现有配置备份兼容，但使用社区独立签名。**从官方版切换前，请务必先在应用内导出配置备份**，卸载官方版后再安装本分支 APK。
2. **LSPosed / Vector 作用域**：安装后在 LSPosed / Vector 管理器中启用模块，按 `META-INF/xposed/scope.list` 勾选作用域（核心为 `com.android.systemui`、`io.github.hyperisland` 等）并重启系统界面。
3. **导入配置**：打开应用恢复备份，或直接在「预设」页选用内置的 iOS 预设微调。

---

## 🔨 构建与云端出包（GitHub Actions）

### 本地构建

确保已安装 **JDK 21** 和 **Android SDK（compileSdk 37.2）**，然后运行：

```bash
# 运行单元测试
./android/gradlew -p android :app:testDebugUnitTest

# 编译 Release APK
./android/gradlew -p android :app:assembleRelease
```

### GitHub Actions 云端出包

本仓库自带 [`.github/workflows/release.yml`](.github/workflows/release.yml)：
- 推送代码到 `main` 自动执行单元测试并上传构建产物；
- 推送 `v*` 标签或在 Actions 页面手动点击 **Run workflow** 自动发布 GitHub Release；
- 如需使用固定个人签名（便于后续直接覆盖升级），请在仓库 `Settings → Secrets and variables → Actions` 中配置以下 4 个 Secret：
  - `KEYSTORE_BASE64`（`.jks` 文件的 Base64 编码）
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`

---

## 📖 上游文档与致谢

- 上游原项目：[**1812z/HyperIsland**](https://github.com/1812z/HyperIsland)
- 上游文档站：[hyperisland.1812z.top](https://hyperisland.1812z.top)
- 许可证与第三方组件声明见 [LICENSE](LICENSE)（GPL-3.0）、[LICENSE-MIT](LICENSE-MIT) 及 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
