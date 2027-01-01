# Windows 客户端

## 使用

安装版和便携版均自带 Windows App Runtime 1.8.12 x64 和 Java 21 运行时。无需联网安装依赖，程序不会向系统注册共享运行时。请在支持原生标题栏自定义的 Windows 系统上使用。解压便携版时选择新目录，完整保留所有 DLL、语言资源、`app` 和 `runtime` 子目录。文件缺失时请重新完整解压或重装 Share2Image。命令行不初始化 Windows App SDK。

点击标题栏齿轮进入设置页。语言、「启动时自动粘贴」和「仅导出卡片」会自动保存。HTTP 代理需要单独点击「保存」。点击左上角返回箭头或按 Esc 回到编辑器，未保存的代理输入会被丢弃。

设置齿轮位于最小化按钮左侧。标题栏空白区域可拖动和双击，最小化、最大化、还原、关闭以及窗口外框由系统处理。动画、圆角和分屏菜单随系统版本、窗口状态和用户设置而变化。

打开 **Share2Image**，在「分享链接」中粘贴一条 Spotify 歌曲、专辑或歌单链接。编辑器自动识别类型，只有歌单会显示「导出版式」。选好版式、导出范围和底色后，点击「另存为PNG」选择文件夹，保存成功后可直接打开输出目录。也可以点击「导出至剪贴板」，再到支持粘贴图片的应用中按 Ctrl+V。请只导出自己有权使用的内容。

第一次启动图形界面会自动填入《千本桜》并加载预览，点击「清空」即可换成自己的链接。安装版和免安装版共用 `%LOCALAPPDATA%\Share2Image\gui.launched`，这是一个空文件，不记录分享链接。首次运行过旧版的用户升级到带此功能的版本时也会看到一次示例。无法创建标记时跳过示例，命令行设置不受影响。

| 分享内容 | 版式 | 带底图（像素） | 仅卡片（像素） |
| --- | --- | --- | --- |
| 歌曲、专辑 | 固定竖版，显示封面、标题和艺人 | 1080 × 1920 | 954 × 1296 |
| 歌单 | 曲目列表（默认），显示歌单信息和最多四首歌 | 1080 × 1080 | 1000 × 1000 |
| 歌单 | 封面卡片，显示封面、歌单名和创建者 | 1080 × 1920 | 954 × 1296 |

「带底图」从主封面自动取色，可在最多六种候选色中手动选择。「仅卡片」移除外层底图，保留透明圆角，无需取色。同一歌单切换版式时沿用当前导出范围和选色，无需重新下载。切回「带底图」可恢复选色。

歌单按公开页面的顺序展示曲目。缩略图不可用时显示序号，头像不可用时省略头像，创建者名称不可用时显示「Spotify 歌单」。如果能读取歌单标题和封面，却没有可展示的曲目，编辑器会提示并切换到「封面卡片」，禁用「曲目列表」。

## 命令行

在安装后新开的 PowerShell 或 CMD 中运行 `ssti [--list | --cover] URL`，每次提供一条完整的 `https://open.spotify.com/` 网址。省略选项时自动使用上表的默认版式。仅歌单接受 `--list`（曲目列表）或 `--cover`（封面卡片），选项须放在网址前。

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
ssti https://open.spotify.com/album/7D2XQNI2pQylrjDB1jsB8J
ssti https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
ssti --cover https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
ssti --list https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
```

复制的链接如果带有 `&`，可去掉问号和后面的分享参数。保留完整链接时请把它放在双引号内。免安装目录可用 `.\ssti.exe` 调用。

- 默认导出带底图的 PNG，自动选色。打开窗口右上角「设置」，开启「仅导出卡片」，之后所有类型的命令都只导出内卡。编辑器临时选择的范围、版式和颜色不会改变命令行设置。
- 图片保存在命令执行时的当前目录，分别命名为 `<ID>.song.png`、`<ID>.album.png`、`<ID>.playlist.png`。两种歌单版式共用命名规则，重名时依次追加编号，如 `<ID>.playlist-2.png`。
- 成功返回 `0`，标准输出只写成品绝对路径。默认列表或指定 `--list` 时若没有可展示的曲目，会自动导出封面卡片，标准错误流给出提示，仍返回 `0`。指定 `--cover` 时无需此提示。运行失败返回 `1`，参数错误返回 `2`，原因写到标准错误流。
- 命令行和 HTTP 代理设置位于 `%LOCALAPPDATA%\Share2Image\settings.properties`。
- 首次使用时缺少设置文件会默认导出整图。已有文件为空、超过 64 KiB、UTF-8 编码错误、缺少 `cli.cardOnly` 或其值无效时，命令在联网前退出并返回 `1`。打开编辑器的「设置」，选择导出范围并保存即可修复。保存时先在同一目录写临时文件，再原子替换旧设置。若目标是同名目录，会保留目录并提示检查路径。
- 客户端自带 Java 运行时和绘图库。获取公开分享信息及封面需要访问 Spotify。无法读取公开页面、资源与链接不匹配或主封面损坏时，程序会提示失败。

## 从源码构建

在 Windows x64 上安装 JDK 21、Gradle 9.1、PowerShell 7 和 MSYS2 UCRT64 的 `mingw-w64-ucrt-x86_64-gcc`。设置 `JAVA_HOME`。编译器不在 PATH 或常见安装目录时，将 `CXX` 设为 UCRT64 下 `g++.exe` 的完整路径。在项目根目录运行以下命令。

```powershell
pwsh -File .\windows\build.ps1
```

如需显式选择开发工具，使用 `-Jdk` 指定 JDK 根目录，使用 `-Gradle` 指定 `gradle.bat`。第一次构建从 Maven Central 和 Google Maven 获取依赖，并从 NuGet 获取经 SHA-512 校验的 Microsoft.WindowsAppSDK.Runtime 1.8.260921001。之后可加 `-Offline` 复用本项目缓存。脚本先运行离线测试，再由 jlink 和 jpackage 生成应用，附带 x64 框架并将免注册 WinRT 清单写入 `Share2Image.exe`。调试原生窗口时应从 `dist/windows/Share2Image/Share2Image.exe` 启动，直接使用 `java.exe` 没有这份清单。

运行 `pwsh -File .\tools\package-windows.ps1` 将从验证过的构建清单生成 `dist/Share2Image-Setup.exe` 与 `dist/Share2Image-Windows-x64-Portable.zip`。离线打包需要事先缓存 Inno Setup 和语言文件。

## 代码导航

| 文件 | 功能 |
| --- | --- |
| `src/main/kotlin/app/share2image/windows/Desktop.kt` | Compose Desktop 主窗口、文件夹选择与等比预览 |
| `WindowTitleBar.kt`、`src/main/cpp/TitleBar.cpp` | 顶部应用标识与设置、系统按钮保留区、AWT 窗口线程与 Windows App SDK 互操作 |
| `build-titlebar.ps1` | 编译 x64 JNI 桥接库 |
| `deploy-runtime.ps1`、`merge-titlebar-manifest.ps1`、`ManifestTool.cs` | 提取自包含组件和许可，合并图形启动器的应用清单并验证激活上下文 |
| `Options.kt` | 封面色板、命令行与 HTTP 代理设置 |
| `Editor.kt` | 输入校验、版式和范围切换、取消旧请求、保存和回链 |
| `Cli.kt` | 校验命令行输入，区分标准输出、标准错误和退出码 |
| `Artwork.kt`、`Credits.kt` | Skiko 离屏绘制竖版和方形列表、文字排版与 PNG 编码 |
| `Storage.kt` | 临时文件、重名保护与用户设置 |
| `../core/src/main/kotlin/` | 双端共用链接、网络、取色与几何尺寸 |
| `src/test/kotlin/app/share2image/windows/WindowsTest.kt` | 不依赖 Spotify 网络的回归测试 |

离线测试使用生成的示例图片。可在 `.build/windows/app/screens/` 查看编辑器截图 `editor.png`、`editor-playlist.png` 和导出样图 `album.png`、`playlist-list.png`、`playlist-cover.png`。报告位于 `.build/windows/app/reports/tests/test/index.html`。

构建后运行 `pwsh -File .\tools\test-windows.ps1` 可离线检查 `ssti.exe` 的参数和错误处理。加 `-Online` 会联网导出公开歌曲、专辑与歌单，核对版式尺寸、命名和重名处理。

在交互式 Windows 桌面运行 `pwsh -File .\tools\test-window.ps1 -Screenshots -Verbose`，会在隔离的配置目录中打开成品副本，检查模块加载路径、窗口样式、标题栏命中区域、最大化、最小化、还原、窄窗与关闭。可通过 `-Image` 指定刚解压的应用目录。截图只用于检查布局。动画、悬停分屏和跨显示器缩放仍需在桌面上确认。
