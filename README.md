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

- **一键仿 iOS 预设**：内置 **纯黑灵动岛（iOS Pure Black）** 与 **液态玻璃（iOS Liquid Glass）** 两套开箱即用预设，应用前弹出覆盖确认，仅改动视觉/动画相关分组，不误覆盖个人 App 规则。
- **仿 iOS 丝滑圆角与轮廓同步（`SmoothIslandMath`）**：支持 `0 ~ 1.5` 平滑曲率，背景绘制与 `ViewOutlineProvider` 轮廓裁剪共享同一套过渡斜坡与路径缓存，展开/收缩动画无裁切错位。
- **双内容常驻岛（Duo Mode）**：左侧实时时间 + 右侧电量与电量环图标（低电量 <10% 自动红环警示、充电绿环），支持按纯黑/浅色玻璃背景与 `follow_background` / `follow_status_bar` 智能适配对比度，并内置单槽位图标缓存零轮询 GC。
- **热点岛拓展（`HotspotIslandHook`）**：实时显示连接设备数（优先 `WifiManager.SoftApCallback` 并兼容双频并发热点）与热点共享接口网速/流量（仅统计 `ap0 / swlan0 / wlan1 / wlan2 / softap0 / ap_br_wlan*`，避免整机流量误导，支持无设备隐藏与图标配色；流量采样运行于独立后台线程，息屏期间自动 0 轮询休眠、亮屏即时恢复）。
- **状态栏自定义与边框样式**：支持状态栏图标隐藏/缩放/水平偏移，以及超级岛描边风格、线宽、透明度与三岛自动平衡补位。
- **纯净零遥测与独立更新源**：彻底移除第三方 Aptabase 遥测 SDK 与上报逻辑；应用内更新检查指向本社区分支 Releases（自动识别 `-ios.N` 修订号），备份/还原内置 `BackupValueSanitizer` 数值范围校验。
- **稳定性修复**：修复澎湃 OS4 液态玻璃在返回/窗口切换动画时因 `PassWindowBlur` 被系统提前关闭导致的闪烁问题、修复液态玻璃半透明背景未反预乘导致的深色混色发白与背光暗边泛白；柔光玻璃与高斯/默认材质退出清理分离、心率岛懒加载上下文修复、临时隐藏规则运行时热切换与全多语言补齐。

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
