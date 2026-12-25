# 吒友爱看红果版开发规范

## 项目范围

- 只维护 Android TV 应用、Go 播放核心和哪吒车机适配。Android 工程在 `android/`，Go 核心在 `core/`。
- 应用名为“吒友爱看红果版”，包名为 `com.neta.zhaguotv`。正式发布默认使用 `standard` 变体，MPV 代码仍属于 Android TV 播放链路。
- 上游来自 [aston314/hongguo-tv](https://github.com/aston314/hongguo-tv)。需要同步时由智能体按提交检查和合并，不自动跟随上游。

## 开发

- 版本唯一来源是根目录 `version.properties`，首版为 `0.0.1 (2026122500)`；`versionCode` 使用 `YYYYMMDDNN` 日期序号格式，每次发布递增。版本码高于旧版 `32025`，支持直接覆盖安装。
- Debug 构建：

  ```sh
  ./gradlew -p android :app:assembleStandardDebug --no-daemon
  ```

- 改 Android 壳、播放器、资源或 Go/TV 页面时，先读目标文件和直接调用方，运行对应的编译或语法检查。Android 车机基线为 Android 11（API 30）。

## 版本、公告与发布

- 版本标签为 `v<versionName>-<versionCode>`。本地构建 APK 名为 `吒友爱看红果版-<versionName>-<versionCode>.apk`；GitHub Release 的更新附件使用 `neta-car-hongguo-tv-<versionName>-<versionCode>.apk`。
- 公告文件放在忽略目录 `build/releases/<versionName>-<versionCode>/release-notes.md`，面向用户写短句和 emoji，只写用户能感知的变化，不写内部实现、许可证或上游链接。公告必须先给用户确认，再发布。
- 本地发布流程：

  ```sh
  python3 scripts/release.py prepare --notes build/releases/0.0.1-1/release-notes.md
  python3 scripts/release.py publish
  ```

- 发布前对照上次正式版，向用户展示本次版本号和完整公告。确认后才推送发布提交、标签或公开 Release。
- `prepare` 在 `main` 的已提交源码上构建 Standard Release；同提交已准备过的产物可复用。发布前核对包名、版本、正式签名，生成 APK、`update.json` 和 `update.apk.sha256`。
- `publish` 先创建或接续草稿，三件附件上传完成后才公开。失败后重跑上传，不重新构建。应用自动检查和镜像下载只使用本项目的 GitHub Release。
- 正式签名沿用旧版证书，SHA-256 为 `fc3352df6e04833e9d6a7e509d4d31cf4d1221ae619d813596ff83e95776da92`。本地密钥为根目录 `keystore.jks`，配置为 `signing.properties`，均不入 Git。

## Git

- 当前仓库从空历史开始。提交只包含当前功能，使用简短中文 Conventional Commit；提交、推送、打标签和公开 Release 需要用户明确授权。
