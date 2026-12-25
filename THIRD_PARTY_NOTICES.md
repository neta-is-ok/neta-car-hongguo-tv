# 第三方声明

## 上游源码

Android TV 基线来自 [aston314/hongguo-tv](https://github.com/aston314/hongguo-tv)，导入提交为 `79338a2075784a1c257c795b6d4831b545a6f7af`。上游及其贡献者保留各自著作权。本项目为有权授权的新增代码和修改采用 [AGPL-3.0-only](LICENSE)，不替代上游授权或第三方许可。

## GPL-3.0-only 组件

以下组件保留原有版权标注及 [GPL-3.0-only](licenses/GPL-3.0-only.txt) 条款：

- [N3urda/hongguoTV](https://github.com/N3urda/hongguoTV/tree/18c37c2afd0567520135abcae312352542f09083)：移植代码保留在 `core/cmd/hongguotv/playback_v5_{sign,carrier,constants}.go`。上游声明也注明了 drpys 提交 `22261ad` 的贡献。
- [OOIUa/hongguo-android v0.8.0](https://github.com/OOIUa/hongguo-android/tree/12e373137e33f0155cbc33484dfdfdfa632c9906)：相关移植保留在 `core/internal/jsresolver/source/official-playback.js` 和随 Go 核心内嵌的 `core/internal/jsresolver/resolver.js`。
- [miaoxiaohu/hongguoTV](https://github.com/miaoxiaohu/hongguoTV/tree/312e7f210bf37d3b47236426f0292201eb403199)：相关配置和实现保留在 `core/internal/playbackprofile/`。

分发含这些组件的安装包时，应保留其许可与署名，并提供对应源码。与 AGPL-3.0 组件组合时，GPL-3.0 组件自身仍适用原许可；见两份许可证的第 13 条。

## 其他依赖和素材

- [margbug01/MyDouyin](https://github.com/margbug01/MyDouyin/tree/fe6d00e4c8d74cb9c3afd9e1d2a5671d719e8d56)：内嵌解析代码与配置中的相关移植沿用 [Apache-2.0](licenses/Apache-2.0-MyDouyin.txt)。
- Goja、goja_nodejs 等依赖的许可文本随 [third-party-licenses.txt](core/cmd/hongguotv/ui/third-party-licenses.txt) 保留。OpenCC 字典按 [Apache-2.0](third_party/opencc/LICENSE) 提供，生成数据的来源和修改见 [NOTICE](core/cmd/hongguotv/ui/chinese-content/NOTICE)。
- MPV 相关组件的来源、版本与许可入口见 [mpv_sources.json](scripts/mpv_sources.json)，JNI 桥接代码的许可随 [android/mpv-jni/LICENSE](android/mpv-jni/LICENSE) 保留。标准版不打包 MPV 原生库。
- 弹幕表情图片按单独授权随应用分发，来源和版权说明见 [表情包说明](core/cmd/hongguotv/ui/emoji/hongguo/README.txt)，不适用本项目的代码许可。
