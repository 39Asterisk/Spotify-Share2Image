# Share2Image 所用组件

- [jsoup 1.21.2](https://jsoup.org/) 用于解析歌曲分享页的 HTML 属性，见 [MIT 许可](jsoup.txt)。
- [Kotlin](https://kotlinlang.org/)、[Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform)、[Skiko](https://github.com/JetBrains/skiko) 与 AndroidX 的许可文本见 [Apache 2.0](Apache-2.0.txt)。[Skia](https://skia.org/) 另附 [Skia 许可](Skia.txt)。版本见各平台的 Gradle 构建文件。
- Windows 运行时由本机 JDK 21 生成，所含组件与第三方声明见应用目录下的 `runtime/legal`。
- Windows 原生标题栏使用 [Microsoft.WindowsAppSDK.Runtime 1.8.260921001](https://www.nuget.org/packages/Microsoft.WindowsAppSDK.Runtime/1.8.260921001) 的 x64 自包含组件。安装包和便携版随附原始许可 `app/WindowsAppSDK-License.txt` 和第三方声明 `app/WindowsAppSDK-NOTICE.txt`。
- Windows 安装包使用 [Inno Setup](https://jrsoftware.org/) 构建，见[许可文本](Inno-Setup.txt)。简体中文消息由 [Kira 等译者](https://github.com/kira-96/Inno-Setup-Chinese-Simplified-Translation)提供。
- 取色思路参考 [icyhy/color_analyzer](https://github.com/icyhy/color_analyzer) 的 Color Thief 调用方式。当前应用中使用 Kotlin 实现，不需要加载远程脚本。
- 分享卡的白色 Spotify 标志来自 [Spotify 提供的品牌资源](https://developer.spotify.com/images/guidelines/design/2024-spotify-full-logo.zip)。商标、歌曲信息和专辑封面归相应权利人所有。本工具为独立测试项目，未获得 Spotify 背书。请只使用有权导出的内容。

本清单列出构建使用的主要组件。项目没有为第三方内容授予再分发权。
