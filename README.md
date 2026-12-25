# 吒友爱看红果版

基于 [aston314/hongguo-tv](https://github.com/aston314/hongguo-tv) Android TV 源码开发的哪吒车机客户端。

本项目贡献者有权授权的原创代码和车机适配改动采用 **GNU AGPL-3.0-only**，全文见 [LICENSE](LICENSE)。上游代码、第三方组件和素材不因此获得新的授权；来源及适用许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

- 应用名：吒友爱看红果版
- 包名：`com.neta.zhaguotv`
- Android 基线：Android 11（API 30）
- 当前版本：`0.0.2 (2026122501)`，见 [version.properties](version.properties)
- `versionCode` 使用 `YYYYMMDDNN` 日期序号格式，高于旧版 `32025`，支持不卸载直接覆盖安装
- 发布仓库：<https://github.com/neta-is-ok/neta-car-hongguo-tv>

## 目录

- `android/`：Android TV 壳、标准播放器和 MPV 播放器
- `core/`：Go 本地服务和 TV 页面
- `scripts/`：Android 构建、MPV 资源和版本发布脚本

桌面、webOS、Linux、Windows WASM、诊断工程和上游历史文档不属于本项目。需要上游新功能时，按提交单独同步。

## 构建

需要 JDK 17/21、Go 1.25、Android SDK API 36、Build Tools 和 Android NDK。先编译 APK 内的 Go 服务，再构建 Android 壳：

```sh
VERSION="$(sed -n 's/^versionName=//p' version.properties)-dev" bash scripts/build_android_binaries.sh
./gradlew -p android :app:assembleStandardDebug --no-daemon
```

本地 APK 固定命名为 `吒友爱看红果版-{versionName}-{versionCode}.apk`，输出到 `android/app/build/outputs/apk/` 下对应的变体目录。GitHub Release 的更新附件仍使用英文文件名。

Release 构建启用 R8 代码压缩、混淆和资源裁剪。`prepare` 会将混淆映射表保存在本地 `dist/<标签>/mapping.txt`，用于还原该版本的崩溃堆栈，不随 APK 上传。

Release 构建默认读取根目录的 `keystore.jks` 和 `signing.properties`。正式证书 SHA-256：

```text
fc3352df6e04833e9d6a7e509d4d31cf4d1221ae619d813596ff83e95776da92
```

## 车机控制

悬浮按钮默认在左侧中段，可以拖动并记住位置。单击打开菜单，双击返回，长按弹出退出确认。功能设置可调整五档大小、两档透明度和悬浮手势。方向盘左键/右键切集；右键双击播放或暂停默认关闭，收到暂停广播会同步暂停。

侧边栏的「吒友爱看设置」也能打开悬浮菜单。「全屏播放 / 退出全屏」和播放器上的全屏按钮效果相同，不改变车机窗口大小。

「全屏模式 / 分屏模式」使用支持 `splitState` 的哪吒车机窗口；普通 Android 仅切换应用系统栏。

## 版本与公告

版本从 `0.0.1 (2026122500)` 起步，`versionCode` 使用 `YYYYMMDDNN` 日期序号格式，版本标签使用 `v<versionName>-<versionCode>`。每次发布先递增 `version.properties`，再在 `build/releases/<versionName>-<versionCode>/release-notes.md` 写公告。

公告面向哪吒车机用户：短句、emoji、直接说新增或修复了什么；不写技术名词、内部实现、许可证和上游信息。完整公告需先给用户确认。

## 更新与发布

正式包在启动时检查更新，回到前台且距上次检查已满 30 分钟时复查，也可用悬浮菜单或「系统与诊断」主动检查。应用只读取本仓库的 GitHub Release：先试上次成功下载的镜像，再按内置线路表切换，GitHub 直连兜底。发现新版后自动下载；线路出错、超时或连续 10 秒低于 100 KiB/s 时切换。下载弹窗可以收起，回到应用后会继续安装流程。

安装包通过大小、SHA-256、包名、版本和签名校验后才交给系统安装器。仍需在系统界面确认；安装器或授权页不可用时，可保存 APK 后手动安装。

发版时先比较上一正式版与本次改动，整理版本号和完整更新说明。在 `main` 提交本次源码和版本后，本地准备正式包：

```sh
python3 scripts/release.py prepare --notes build/releases/0.0.1-1/release-notes.md
```

公告确认后运行发布命令。脚本会显示完整公告，输入本次标签后才会推送：

```sh
python3 scripts/release.py publish
```

脚本推送构建所用的提交和版本标签，创建或接续草稿，上传正式签名 APK、`update.json` 和 `update.apk.sha256`，三个附件上传成功后才公开并设为最新版。网络中断后直接重跑 `publish`，复用 `dist/<标签>/` 的签名包。只推送 `main` 不会向车机发出更新。
