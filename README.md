<p align="center">
  <img src="windows/src/main/resources/share2image.png" width="80" alt="Share2Image 图标">
</p>

<h1 align="center">Spotify-Share2Image</h1>

<p align="center">
  把一条 Spotify 歌曲链接变成一张 PNG 分享卡。<br>
  <strong>v1.0.0-beta.1 · Windows 10 / 11 x64 · Android 10+</strong>
</p>

<p align="center">
  <a href="https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.1">下载 Beta 1</a> ·
  <a href="#发布文件">发布文件</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#windows-命令行">命令行</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="#引用项目与致谢">引用项目与致谢</a>
</p>

粘贴歌曲链接，Share2Image 会读取歌名、艺人和专辑封面，从封面中提取最多 6 个底色。你可以直接使用推荐配色，换一个喜欢的颜色，或去掉底图，只保留卡片。整个过程无需登录 Spotify 或配置 API 密钥。

<p align="center">
  <img src="docs/images/windows-editor.png" width="740" alt="Windows 编辑器，左侧可粘贴歌曲链接、切换导出范围和选择封面色，右侧实时预览分享卡">
  <br>
  <sub>Windows 编辑器预览，使用离线测试曲目和示例封面。</sub>
</p>

| 导出范围 | PNG 尺寸 | 画面 |
| --- | --- | --- |
| **带底图**（默认） | 1080 × 1920 | 9∶16 竖图，歌曲卡片居中，支持自动取色和手动选色 |
| **仅卡片** | 954 × 1296 | 保留封面、歌名、艺人和 Spotify 标志，移除外层留白，圆角外透明 |

## 发布文件

| 平台 | 下载 v1.0.0-beta.1 | 说明 |
| --- | --- | --- |
| Windows 安装版 | [Spotify-Share2Image_v1.0.0_Windows-x64-Installer.exe](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.0-beta.1/Spotify-Share2Image_v1.0.0_Windows-x64-Installer.exe) | 含编辑器和 Java 运行时，可将 `ssti` 添加到用户 PATH |
| Android 10 及以上 | [Spotify-Share2Image_v1.0.0_Android-Universal.apk](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.0-beta.1/Spotify-Share2Image_v1.0.0_Android-Universal.apk) | 通用 APK，支持粘贴链接及接收 Spotify 分享 |

下载后可用 [SHA256SUMS.txt](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.0-beta.1/SHA256SUMS.txt) 核对以上两个文件。Windows 程序未做代码签名。Android APK 使用调试签名。

Beta 1 基于提交 [8f58af4](https://github.com/39Asterisk/Spotify-Share2Image/commit/8f58af4bf8d17af91ea893af9e1a69521c5f2a66e00c8e47647d8b4fc588cd7d) 构建，应用内版本号为 `0.1.0`。为保留下载地址，附件名中的版本写作 `v1.0.0`。本版仅支持歌曲，未发布 Windows 便携包。

## 快速开始

安装后可以用 Adele 的 [Rolling in the Deep](https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk) 试用。

### Windows

1. 运行以 `Windows-x64-Installer.exe` 结尾的安装包。要使用命令行，请保留添加到用户 PATH 的选项。
2. 在「歌曲链接」中粘贴完整网址。预览加载后，选择「带底图」或「仅卡片」。
3. 点击「导出 PNG」并选择文件夹。若文件重名，程序会依次追加 `-2`、`-3`，保留已有图片。

### Windows 命令行

安装后新开终端，进入希望保存图片的目录，执行以下命令。

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
```

默认生成 `1c8gk2PeTE04A1pIDH9YMk.song.png`，并在终端输出文件的完整路径。如果自行构建，可在生成的程序目录中用 `.\ssti.exe` 加网址运行。

- **只导出卡片**。在桌面编辑器右上角打开「设置」，勾选「仅导出卡片」并保存。之后仍使用 `ssti URL`。编辑器中的临时选色和导出范围不会改变命令行偏好。
- **链接含有分享参数**。直接粘贴到图形界面即可。命令行无引号调用时，删去 `?` 及后面的内容，避免终端把 `&` 当成控制符。
- **脚本调用**。成功返回 `0`，获取歌曲、渲染、配置或保存失败返回 `1`，参数或链接错误返回 `2`。失败原因写入标准错误流。

### Android

1. 安装以 `Android-Universal.apk` 结尾的文件，在 Spotify 的歌曲分享菜单中选择 **Share2Image**，也可以直接在「制作」页粘贴链接。
2. 选择导出范围。带底图时，点「自动取色」试选颜色，确认后应用，取消可恢复原来的选择。
3. 点「导出 PNG」，选择「保存到相册」或「分享图片」。相册文件保存在 `Pictures/Share2Image`。

Android 12 及以上支持系统动态色。应用可跟随系统或单独切换浅色、深色主题，已选的分享图底色保持不变。

## 支持的链接与数据来源

- 支持 `https://open.spotify.com/track/<22 位歌曲 ID>` 和带 `/intl-xx/` 地区前缀的歌曲链接。每次处理一首歌，暂不支持短链接、专辑和歌单。
- 应用只用歌曲 ID 构建请求，忽略 `si`、`utm_source`、`sci` 等分享参数。歌名、艺人和封面来自联网读取的公开分享页，取色与绘图在本机完成。
- 如果歌曲在当前地区不可用、分享页结构变化或封面无法下载，可能无法生成图片。两端使用不同的字体和绘图引擎，文字换行和像素细节可能略有差别。

## 从源码构建

在 Windows 上用 PowerShell 7 进入项目根目录。按目标平台设置 `JAVA_HOME`，首次构建需要联网。

| 平台 | 构建环境 | 产物 |
| --- | --- | --- |
| Windows | JDK 21、Gradle 9.1.0 | `dist/windows/Share2Image/`、`dist/Share2Image-Setup.exe` |
| Android | JDK 17、Android SDK Platform 36、Build-Tools 36.0.0、Platform-Tools | `dist/Share2Image.apk` |

```powershell
# Windows 先运行测试并生成应用目录，再编译安装程序
pwsh -File .\windows\build.ps1
pwsh -File .\tools\package-windows.ps1

# Android 使用项目自带的 Gradle Wrapper 编译调试包并执行静态检查
pwsh -File .\tools\android-build.ps1 -Lint
```

发布时，Android APK 已通过构建和验签，尚未在真机或模拟器上运行。详见[测试记录](docs/test-report.md)、[验收清单](spec/acceptance.json)和[构建与维护指南](docs/implementation.md)。

## 引用项目与致谢

### 封面取色

感谢 [icyhy/color_analyzer](https://github.com/icyhy/color_analyzer) 提供的取色示例。其[网页实现](https://github.com/icyhy/color_analyzer/blob/master/public/index_vanilla.html#L292-L339)调用 [Color Thief](https://github.com/lokesh/color-thief) 的 `getPalette(previewImg, 6)` 提取 6 个候选色。该项目使用的 [2.3.0 版](https://github.com/lokesh/color-thief/blob/v2.3.0/src/color-thief.js) 通过 [quantize](https://github.com/lokesh/quantize) 对相近颜色进行分组。

Share2Image 在两端共用的 [Palette.kt](core/src/main/kotlin/app/share2image/core/Palette.kt) 中用 Kotlin 实现取色。程序按亮度对候选色排序，优先推荐亮度最接近 57（范围 0–255）的颜色。单色封面直接保留原色。运行时无需加载上述 JavaScript 库。

### 开发与打包

| 项目 | 在 Share2Image 中的用途 |
| --- | --- |
| [Kotlin](https://github.com/JetBrains/kotlin) · [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | 双端共享逻辑、后台任务与取消过期请求 |
| [jsoup](https://github.com/jhy/jsoup) | 解析 Spotify 公开分享页中的 HTML 元数据 |
| [Jetpack Compose](https://developer.android.com/develop/ui/compose) · [Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3) | Android 编辑器、动态色和主题 |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) | Windows 桌面编辑器 |
| [Skiko](https://github.com/JetBrains/skiko) · [Skia](https://github.com/google/skia) | Windows 图形界面和命令行共用的图片绘制与 PNG 编码 |
| [Gradle](https://github.com/gradle/gradle) · [JUnit 4](https://github.com/junit-team/junit4) | 项目构建与 Windows 自动化测试 |
| [Inno Setup](https://github.com/jrsoftware/issrc) · [Tools.InnoSetup](https://github.com/vslavik/nuget-tools-innosetup) · [简体中文翻译](https://github.com/kira-96/Inno-Setup-Chinese-Simplified-Translation) | Windows 安装程序、编译工具获取和中文界面 |

## 品牌与许可

本项目的许可证见 [GNU Affero General Public License v3.0](LICENSE)。第三方组件与品牌素材各自适用的许可见[第三方声明](licenses/NOTICES.md)。

Share2Image 是独立项目，与 Spotify 无隶属关系。卡片中的 Spotify 标志来自 [Spotify 官方品牌资源](https://developer.spotify.com/images/guidelines/design/2024-spotify-full-logo.zip)。商标、歌曲信息和专辑封面归相应权利人所有，请仅保存和分享有权使用的内容。

有关 Spotify 素材的使用说明，请查阅[品牌规范](https://developer.spotify.com/personal/documentation/design)、[开发者条款](https://developer.spotify.com/terms)和[平台政策](https://developer.spotify.com/policy)。
