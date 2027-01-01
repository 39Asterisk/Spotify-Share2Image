<p align="center">
  <img src="windows/src/main/resources/share2image.png" width="80" alt="Share2Image 图标">
</p>

<h1 align="center">Spotify-Share2Image</h1>

<p align="center"><strong>简体中文</strong> · <a href="README.en.md">English</a></p>

<p align="center">
  <a href="https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml"><img src="https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml/badge.svg?branch=main" alt="Windows 与 Android 构建状态"></a>
</p>

<p align="center">
  把 Spotify 歌曲、专辑或歌单链接变成 PNG 分享卡。<br>
  <strong>v1.0.3-Release · Windows 10 / 11 x64 · Android 10+</strong>
</p>

<p align="center">
  <a href="https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.3-release">下载 v1.0.3 正式版</a> ·
  <a href="#发布文件">发布文件</a> ·
  <a href="#版本记录">版本记录</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#windows-命令行">命令行</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="#引用项目与致谢">引用项目与致谢</a>
</p>

粘贴一条链接，Share2Image 会自动识别分享内容，从封面中提取最多 6 个底色。可以使用推荐配色、自己选色，或去掉底图，只保留卡片。整个过程无需登录 Spotify 或配置 API 密钥。

<p align="center">
  <img src="docs/images/windows-playlist.png" width="740" alt="Windows 编辑器，左侧可切换歌单版式、导出范围和封面色，右侧实时预览曲目列表">
  <br>
  <sub>Windows 编辑器预览，使用离线测试曲目和示例封面。</sub>
</p>

| 内容 | 导出版式 | 带底图（默认） | 仅卡片 |
| --- | --- | --- | --- |
| 歌曲、专辑 | 固定竖版，显示封面、标题和艺人 | 1080 × 1920 | 954 × 1296 |
| 歌单 | **曲目列表**（默认），显示封面、创建者和最多四首歌 | 1080 × 1080 | 1000 × 1000 |
| 歌单 | **封面卡片**，显示大封面、歌单名和创建者 | 1080 × 1920 | 954 × 1296 |

只有歌单会显示「导出版式」。切换版式会保留导出范围和已选底色。使用「仅卡片」时移除外框，圆角外透明，切回「带底图」可继续选色。

## 发布文件

**v1.0.3 新增**链接栏粘贴按钮和可选的「启动时自动粘贴」。Windows 设置页现在直接在主窗口内打开，返回后保留当前预览、版式和选色。

**Android 用户从 Beta 3 或更早版本升级时，请先保存需要的内容，再卸载旧版并安装正式版。** 旧版使用调试证书，无法直接覆盖安装。卸载会清除外观设置等应用私有数据。后续 Beta 和正式版共用同一把发布密钥，可正常覆盖升级。

| 平台 | 下载 v1.0.3-Release | 说明 |
| --- | --- | --- |
| Windows 安装版 | [Spotify-Share2Image_v1.0.3-Release_Windows-x64-Installer.exe](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Windows-x64-Installer.exe) | 含编辑器和 Java 运行时，可将 `ssti` 添加到用户 PATH |
| Windows 便携版 | [Spotify-Share2Image_v1.0.3-Release_Windows-x64-Portable.zip](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Windows-x64-Portable.zip) | 完整解压后运行，内含 `Share2Image.exe`、`ssti.exe` 和 Java 运行时 |
| Android 10 及以上 | [Spotify-Share2Image_v1.0.3-Release_Android-Universal.apk](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Android-Universal.apk) | 通用 APK，版本码 8，支持粘贴链接及接收 Spotify 分享 |
| 源码 | [Spotify-Share2Image_v1.0.3-Release_Source.zip](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Source.zip) | 与[正式版标签](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.3-release)对应的源码快照 |

下载后可用 [SHA256SUMS.txt](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/SHA256SUMS.txt) 核对以上四个文件。Windows 程序未做代码签名。

## 快速开始

在「设置 → 语言」中选择简体中文或 English。选中后立即生效，每台设备会记住自己的选择。切换语言时保留当前链接、版式和选色。歌单署名随语言切换，曲名和作者名保留原文。

**English** · [Read the English guide](README.en.md). To switch the app to English, open **设置 → 语言** and choose **English**.

**粘贴和清空链接。** 链接栏为空时，点击右侧的剪贴板图标即可粘贴。有内容时，点击同一位置的 × 清空输入。

**启动时自动粘贴**默认关闭。开启后，应用启动时检查一次剪贴板，只有识别到单条有效的 Spotify 链接才会自动填入并加载预览。Android 会优先恢复编辑内容或接收外部分享，从后台切回时不会重复读取。

Windows 和 Android 均支持在「设置 → 网络」中配置 HTTP 代理。

### Windows

1. 使用安装版时，运行以 `Windows-x64-Installer.exe` 结尾的文件。如需在任意目录使用 `ssti`，请保留添加到用户 PATH 的选项。便携版请先将 ZIP 完整解压到新目录，再打开 `Share2Image` 文件夹中的 `Share2Image.exe`，保留所有 DLL 和子目录。
2. 在「分享链接」中粘贴完整网址。歌单可在「曲目列表」和「封面卡片」之间切换。选择「带底图」或「仅卡片」并检查预览。
3. 点击「导出至剪贴板」可直接复制图片。要保存文件，点击「另存为PNG」并选择文件夹。若文件重名，程序会依次追加 `-2`、`-3`，保留已有图片。

Windows 编辑器将标题栏与应用顶部合为一行。点击最小化按钮左侧的齿轮进入设置页，点击返回箭头或按 Esc 回到编辑器。语言和开关自动保存，HTTP 代理单独保存。安装版和便携版均自带 Windows App Runtime 1.8.12 x64 和 Java 21 运行时，无需另装。图形界面仍需系统支持原生标题栏自定义。

首次成功打开图形界面时会填入《千本桜》的分享链接并加载预览。同一 Windows 用户的安装版与免安装版共用这次启动记录。清空后再打开不会回填，运行 `ssti` 也不会消耗这次机会。

### Windows 命令行

安装后新开终端，进入希望保存图片的目录。以下示例依次导出单曲、专辑、歌单列表和歌单封面。免安装版请在解压后的程序目录中将 `ssti` 换成 `.\ssti.exe`。

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
ssti https://open.spotify.com/album/7D2XQNI2pQylrjDB1jsB8J
ssti https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
ssti --cover https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
```

每次执行都会在当前目录生成一张图片，并在终端输出完整路径。文件名分别为 `<ID>.song.png`、`<ID>.album.png`、`<ID>.playlist.png`。

歌单默认导出曲目列表，也可以在网址前写 `--list` 或 `--cover` 选择列表或封面。歌曲和专辑直接使用 `ssti URL`。

- **只导出卡片**。在桌面编辑器右上角打开「设置」，开启「仅导出卡片」。之后仍使用 `ssti URL`。编辑器中的临时选色和导出范围不会改变命令行偏好。
- **链接含有分享参数**。直接粘贴到图形界面即可。命令行无引号调用时，删去 `?` 及后面的内容，避免终端把 `&` 当成控制符。
- **脚本调用**。成功返回 `0`，获取内容、渲染、配置或保存失败返回 `1`，参数或链接错误返回 `2`。失败原因和版式回退提示写入标准错误流。

### Android

1. 安装以 `Android-Universal.apk` 结尾的文件，在 Spotify 的歌曲、专辑或歌单分享菜单中选择 **Share2Image**，也可以直接在「制作」页粘贴链接。
2. 检查版式，选择导出范围。带底图时，点「自动取色」试选颜色，确认后应用，取消可恢复原来的选择。
3. 点「导出 PNG」，选择「保存到相册」或「分享图片」。相册文件保存在 `Pictures/Share2Image`。

Android 12 及以上支持系统动态色。应用可跟随系统或单独切换浅色、深色主题，已选的分享图底色保持不变。

当前源码构建的 Android 版在全新安装后第一次从桌面打开时，会自动填入一条示例歌曲链接并加载预览。清空后不会再填入。若第一次通过 Spotify 分享打开，则直接使用你分享的链接。覆盖升级不会触发示例。

## 支持的链接与数据来源

- 支持 `https://open.spotify.com/` 下的 `track/`、`album/`、`playlist/` 链接和带 `/intl-xx/` 地区前缀的地址。资源 ID 为 22 位字母或数字。每次处理一个链接，暂不支持短链接。
- 应用根据资源类型和 ID 构建请求，忽略 `si`、`utm_source`、`sci` 等分享参数。资料来自公开分享页，取色与绘图在本机完成。
- 歌单按公开页面的顺序展示最多四首歌。缺头像时省略头像，单曲缺图时显示序号。若能读取歌单封面和名称但取不到曲目，应用会提示并改用封面卡片，`ssti --list` 也会这样处理。
- 私密资源、地区限制、网页结构变化或主封面下载失败可能导致无法生成图片。两端使用不同的字体和绘图引擎，文字换行和像素细节可能略有差别。

## 从源码构建

在 Windows 上用 PowerShell 7 进入项目根目录。按目标平台设置 `JAVA_HOME`，首次构建需要联网。

| 平台 | 构建环境 | 产物 |
| --- | --- | --- |
| Windows | JDK 21、Gradle 9.1.0、MSYS2 UCRT64 g++ | `dist/windows/Share2Image/`、`dist/Share2Image-Setup.exe`、`dist/Share2Image-Windows-x64-Portable.zip` |
| Android | JDK 17、Android SDK Platform 36、Build-Tools 36.0.0、Platform-Tools | `dist/Share2Image.apk` |

```powershell
# Windows 先运行测试并生成应用目录，再从同一份清单生成安装程序和便携 ZIP
pwsh -File .\windows\build.ps1
pwsh -File .\tools\package-windows.ps1

# Android 使用项目自带的 Gradle Wrapper 编译调试包并执行静态检查
pwsh -File .\tools\android-build.ps1 -Lint
```

Android Release 构建和签名步骤见[构建与维护指南](docs/implementation.md#android)。另见[测试记录](docs/test-report.md)和[验收清单](spec/acceptance.json)。

### GitHub Actions

推送到 `main` 或向它提交 PR 时，[Share2Image CI](https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml) 并行检查 Windows 和 Android。手动选择 **Run workflow** 可以下载 Windows 安装版、便携版和 Android 调试包，保留 7 天。调试包仅供测试，不能覆盖安装已发布的 APK。

维护者首次发布前需[配置 Android 签名环境](docs/implementation.md#配置-android-签名环境)。在 `main` 历史提交上新建 Beta 或正式版标签后，工作流会自动签名、验签并[准备发布草稿](docs/implementation.md#github-actions-发布流程)，由维护者复核后手动发布。正式下载请前往 [Releases](https://github.com/39Asterisk/Spotify-Share2Image/releases)。

## 版本记录

| 发布说明与下载 | 应用版本 | 对应文档 | 原始构建提交 | 主要变化 |
| --- | --- | --- | --- | --- |
| [v1.0.3-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.3-release) | `1.0.3-Release` | [正式版使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.3-release/README.md) | [v1.0.3-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.3-release) | 双端新增粘贴按钮和可选的启动自动粘贴，Windows 设置改为窗口内页面 |
| [v1.0.2-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.2-release) | `1.0.2-Release` | [正式版使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.2-release/README.md) | [v1.0.2-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.2-release) | 双端支持中英文切换，Windows 可复制图片到剪贴板 |
| [v1.0.1-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.1-release) | `1.0.1-Release` | [正式版使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.1-release/README.md) | [v1.0.1-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.1-release) | Windows 和 Android 支持 HTTP 代理 |
| [v1.0.0-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-release) | `1.0.0-Release` | [正式版使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-release/README.md) | [v1.0.0-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.0-release) | GitHub Actions 自动签署 Android 发布包，修复「导出 PNG」按钮的读屏名称 |
| [v1.0.0-beta.3](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.3) | `1.0.0-beta.3` | [Beta 3 使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.3/README.md) | [d396652](https://github.com/39Asterisk/Spotify-Share2Image/commit/d3966527d6b8e2f50dc75133fab98a04b0393c7d6a02d1af5b2a8450699e3dd0) | 改进预览加载，新增首次启动示例和 Windows 原生标题栏 |
| [v1.0.0-beta.2](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.2) | `0.1.1` | [Beta 2 使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.2/README.md) | [db6f113](https://github.com/39Asterisk/Spotify-Share2Image/commit/db6f113ba898c9b5119b33be0dedf8bcd00572de21a9ff6b44816e375a7a845d) | 新增专辑、公开歌单和 Windows 便携包 |
| [v1.0.0-beta.1](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.1) | `0.1.0` | [Beta 1 使用说明](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.1/README.md) | [8f58af4](https://github.com/39Asterisk/Spotify-Share2Image/commit/8f58af4bf8d17af91ea893af9e1a69521c5f2a66e00c8e47647d8b4fc588cd7d) | 首次支持歌曲分享卡和 `ssti` 命令行 |

Beta 1 和 Beta 2 后来统一了标签名，已发布的应用仍显示原版本号。三个 Beta 标签均包含后续文档修订，程序代码与原始构建一致。如需复现 Beta 构建，请使用对应发布页的源码附件或上表中的原始构建提交。

## 引用项目与致谢

### 封面取色

感谢 [icyhy/color_analyzer](https://github.com/icyhy/color_analyzer) 提供的取色示例。其[网页实现](https://github.com/icyhy/color_analyzer/blob/master/public/index_vanilla.html#L292-L339)调用 [Color Thief](https://github.com/lokesh/color-thief) 的 `getPalette(previewImg, 6)` 提取 6 个候选色。该项目使用的 [2.3.0 版](https://github.com/lokesh/color-thief/blob/v2.3.0/src/color-thief.js) 通过 [quantize](https://github.com/lokesh/quantize) 对相近颜色进行分组。

Share2Image 在两端共用的 [Palette.kt](core/src/main/kotlin/app/share2image/core/Palette.kt) 中用 Kotlin 实现取色。程序优先推荐亮度最接近 57（范围 0–255）的候选色。歌单若首选色接近黑色，会尝试从封面的中间色调生成更易分辨的渐变，原来的深色仍可手动选择。单色封面直接保留原色。运行时无需加载上述 JavaScript 库。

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
