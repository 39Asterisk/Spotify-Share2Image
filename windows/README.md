# Windows 客户端

## 使用

打开安装后的 **Share2Image**，粘贴一条 Spotify 歌曲链接。识别完成后可以更换底色或切换到「仅卡片」。点击「导出 PNG」选择文件夹，保存成功后可直接打开输出目录。只导出自己有权使用的内容。

命令行只接受一条完整的歌曲网址。在安装后新开的 PowerShell 或 CMD 中运行以下命令。

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
```

复制的链接如果带有 `&`，可去掉问号和后面的分享参数。保留完整链接时请把它放在双引号内。免安装目录可用 `.\ssti.exe` 调用。

- 默认生成 1080 × 1920 的带底图 PNG。打开窗口右上角「设置」，勾选「仅导出卡片」并保存，之后的命令生成 954 × 1296 的内卡。
- 命令行设置位于 `%LOCALAPPDATA%\Share2Image\settings.properties`。图形界面的颜色和范围不会更改它。
- 成功返回 `0`，标准输出只写成品路径。运行失败返回 `1`，参数错误返回 `2`，原因写到标准错误。相同歌曲再次保存时在文件名后追加编号。
- 自带 Java 运行时和绘图库。获取歌曲信息及专辑封面需要访问 Spotify。网络超时、非公开曲目或页面缺少字段时会提示失败。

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
| `Editor.kt` | 界面状态、输入校验、取消旧请求、保存和回链 |
| `Cli.kt` | 校验命令行输入，区分标准输出、标准错误和退出码 |
| `Artwork.kt`、`Credits.kt` | Skiko 离屏绘制、文字换行和 PNG 编码 |
| `Storage.kt` | 临时文件、重名保护与用户设置 |
| `../core/src/main/kotlin/` | 双端共用链接、网络、取色与几何尺寸 |
| `src/test/kotlin/app/share2image/windows/WindowsTest.kt` | 不依赖 Spotify 网络的回归测试 |

测试仅在临时目录使用生成的色带图片。可查看 `.build/windows/app/screens/editor.png` 检查编辑器实际组件的布局，报告在 `.build/windows/app/reports/tests/test/index.html`。
