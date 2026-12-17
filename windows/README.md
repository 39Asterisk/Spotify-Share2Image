# Windows 客户端

## 使用

打开 **Share2Image**，在「分享链接」中粘贴一条 Spotify 歌曲、专辑或歌单链接。编辑器自动识别类型，只有歌单会显示「导出版式」。选好版式、导出范围和底色后，点击「导出 PNG」选择文件夹，保存成功后可直接打开输出目录。请只导出自己有权使用的内容。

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

- 默认导出带底图的 PNG，自动选色。打开窗口右上角「设置」，勾选「仅导出卡片」并保存，之后所有类型的命令都只导出内卡。编辑器临时选择的范围、版式和颜色不会改变命令行设置。
- 图片保存在命令执行时的当前目录，分别命名为 `<ID>.song.png`、`<ID>.album.png`、`<ID>.playlist.png`。两种歌单版式共用命名规则，重名时依次追加编号，如 `<ID>.playlist-2.png`。
- 成功返回 `0`，标准输出只写成品绝对路径。默认列表或指定 `--list` 时若没有可展示的曲目，会自动导出封面卡片，标准错误流给出提示，仍返回 `0`。指定 `--cover` 时无需此提示。运行失败返回 `1`，参数错误返回 `2`，原因写到标准错误流。
- 命令行设置位于 `%LOCALAPPDATA%\Share2Image\settings.properties`。
- 首次使用时缺少设置文件会默认导出整图。已有文件为空、超过 64 KiB、UTF-8 编码错误、缺少 `cli.cardOnly` 或其值无效时，命令在联网前退出并返回 `1`。打开编辑器的「设置」，选择导出范围并保存即可修复。保存时先在同一目录写临时文件，再原子替换旧设置。若目标是同名目录，会保留目录并提示检查路径。
- 客户端自带 Java 运行时和绘图库。获取公开分享信息及封面需要访问 Spotify。无法读取公开页面、资源与链接不匹配或主封面损坏时，程序会提示失败。

## 从源码构建

在 Windows x64 上安装 JDK 21、Gradle 9.1 和 PowerShell 7。设置 `JAVA_HOME`，在项目根目录运行以下命令。

```powershell
pwsh -File .\windows\build.ps1
```

如需显式选择开发工具，使用 `-Jdk` 指定 JDK 根目录，使用 `-Gradle` 指定 `gradle.bat`。第一次构建从 Maven Central 和 Google Maven 获取依赖，之后可加 `-Offline` 复用本项目缓存。脚本先运行离线测试，再由 jlink 和 jpackage 生成完整的 `dist/windows/Share2Image/` 目录。发布时保持两个 EXE 与 `app`、`runtime` 子目录在一起。

## 代码导航

| 文件 | 功能 |
| --- | --- |
| `src/main/kotlin/app/share2image/windows/Desktop.kt` | Compose Desktop 主窗口、文件夹选择与等比预览 |
| `Options.kt` | 封面色板与独立的命令行设置 |
| `Editor.kt` | 输入校验、版式和范围切换、取消旧请求、保存和回链 |
| `Cli.kt` | 校验命令行输入，区分标准输出、标准错误和退出码 |
| `Artwork.kt`、`Credits.kt` | Skiko 离屏绘制竖版和方形列表、文字排版与 PNG 编码 |
| `Storage.kt` | 临时文件、重名保护与用户设置 |
| `../core/src/main/kotlin/` | 双端共用链接、网络、取色与几何尺寸 |
| `src/test/kotlin/app/share2image/windows/WindowsTest.kt` | 不依赖 Spotify 网络的回归测试 |

离线测试使用生成的示例图片。可在 `.build/windows/app/screens/` 查看编辑器截图 `editor.png`、`editor-playlist.png` 和导出样图 `album.png`、`playlist-list.png`、`playlist-cover.png`。报告位于 `.build/windows/app/reports/tests/test/index.html`。

构建后运行 `pwsh -File .\tools\test-windows.ps1` 可离线检查 `ssti.exe` 的参数和错误处理。加 `-Online` 会联网导出公开歌曲、专辑与歌单，核对版式尺寸、命名和重名处理。
