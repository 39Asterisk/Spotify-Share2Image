# 构建和维护指南

[返回使用说明](../README.md) · [验收清单](../spec/acceptance.json) · [第三方组件](../licenses/NOTICES.md)

## 先看一次导出经过的代码

1. Windows 和 Android 用 [Spotify.parseLink](../core/src/main/kotlin/app/share2image/core/Spotify.kt) 从分享文案提取单个网址，交给 `parseUrl` 校验。`ssti`、网页标签和跳转地址直接用 `parseUrl`，只接受完整网址。两种入口都拒绝超过 8192 个字符的输入以及紧挨在一起的多个网址。资源类型和区分大小写的 22 位 ID 决定 `Spotify.load` 加载的内容，用户的跟踪参数不会转发。
2. [PublicHttp](../core/src/main/kotlin/app/share2image/core/PublicHttp.kt) 按类型和 ID 构建请求。歌曲只读 HTML 头部，解压后上限 1 MiB。专辑和歌单还要读正文，使用中文地区前缀，上限 2 MiB。主封面上限 8 MiB，单张缩略图上限 1 MiB。每次跳转都重新检查目的地址，分享页必须保持原类型和 ID。
3. [SharePage](../core/src/main/kotlin/app/share2image/core/SharePage.kt) 用 jsoup 解析公开页。所有非空的 `og:url`、`link[rel=canonical]` 和 `og:type` 都应与输入相符，确认后才下载封面。专辑和歌单需有地址或类型声明。单曲兼容缺少这些声明的旧页面。歌曲保留合作艺人顺序，专辑读取专辑艺人，歌单只从作者区域或明确的作者标签读取昵称。三者统一为 [ShareItem](../core/src/main/kotlin/app/share2image/core/ShareItem.kt)。
4. 需要底图时，把封面等比缩到最长边至多 512 像素，交给 [Palette](../core/src/main/kotlin/app/share2image/core/Palette.kt)。每 10 个像素采样一次，忽略低透明度及接近纯白的样本。每个 RGB 通道保留 5 位，用改进的中位切分法提取最多 6 个代表色。以 `(299R + 587G + 114B) / 1000` 表示亮度，优先选择最接近 57 的候选色。多色歌单首选色亮度低于 32 时，`forResource` 会尝试从中间色调生成推荐色，并保留原深色。单色封面保留原色，完全透明的封面拒绝导出。
5. [Geometry 和 ListGeometry](../core/src/main/kotlin/app/share2image/core/Geometry.kt) 统一规定外框、内卡、封面、文字区域和标志的位置。竖版内卡从 (63, 312) 开始，方形列表从 (40, 40) 开始，仅卡片以 (0, 0) 为原点。竖版按可用高度调整字阶，放不下时提示。列表单行缩字后仍超宽则省略。Windows 预览和保存复用同一份 PNG，Android 预览和保存使用同一张位图。
6. [Windows 保存逻辑](../windows/src/main/kotlin/app/share2image/windows/Storage.kt) 在目标目录写临时文件，再用不覆盖的方式移动到最终文件名。若重名，继续尝试带编号的新文件名。[Android 保存逻辑](../android/src/main/kotlin/app/share2image/android/ImageOutput.kt) 使用 MediaStore 待发布记录。编码完成才发布，失败时撤销记录。分享走私有缓存和 FileProvider，仅临时授予读取权限。

### 专辑与歌单的加载和版式

[SpotifyLink.kt](../core/src/main/kotlin/app/share2image/core/SpotifyLink.kt) 定义了 `SpotifyLink.Track`、`SpotifyLink.Album`、`SpotifyLink.Playlist`。用 `Spotify.parseLink(text)` 离线识别资源，从返回值读取 `id` 和去掉跟踪参数的 `url`。比较资源时要同时核对类型和 ID，不能仅凭相同的 ID 认定为同一对象。

[Collections.kt](../core/src/main/kotlin/app/share2image/core/Collections.kt) 为两类资源分别实现 `SpotifyLoader`。歌单优先按 `music:song` 的顺序匹配正文行，最多四首，重复的歌曲保留独立位置。头像和行封面按地址去重后最多并发下载三张，整批最多等待 12 秒。缺少头像时省略，缺少行封面时显示序号。没有可展示的曲目时，界面提示并改用封面，命令行在标准错误流提示，成功时标准输出仍只有文件路径。

`layoutFor` 统一决定三个入口使用的版式，`CardLayout` 提供尺寸，导出范围单独控制外框。歌曲和专辑始终使用 `COVER`，新歌单默认 `LIST`。编辑器切换版式复用主封面、头像、曲目和色板。`ssti --cover` 跳过头像和曲目缩略图下载。竖版带底图为 1080 × 1920，仅卡片为 954 × 1296。列表分别为 1080 × 1080 和 1000 × 1000。

### 修改某项功能时从哪里开始

| 要修改的内容 | 代码位置 | 建议回归检查 |
| --- | --- | --- |
| 接入新的分享字段 | SharePage.kt、Spotify.kt、Collections.kt | 在 [CoreChecks.kt](../core/src/test/kotlin/app/share2image/core/CoreChecks.kt) 和 [CollectionChecks.kt](../core/src/test/kotlin/app/share2image/core/CollectionChecks.kt) 构造缺字段、身份冲突、实体和合作艺人页面，再验证真实链接 |
| 图片位置和排版 | Geometry.kt、两端的 Artwork.kt、Windows Credits.kt、Android PlaylistArtwork.kt | 同时导出四种尺寸，检查圆角、中文、长标题和末行渐隐 |
| 桌面交互与 CLI | [Windows 模块说明](../windows/README.md) | 检查快速换歌、导出期间换歌、设置保存后重启、并发重名写入 |
| Android 交互 | [ShareEditor.kt](../android/src/main/kotlin/app/share2image/android/ShareEditor.kt)、[MakePage.kt](../android/src/main/kotlin/app/share2image/android/MakePage.kt)、[EditorPanels.kt](../android/src/main/kotlin/app/share2image/android/EditorPanels.kt) | 深浅色、动态色、窄屏及大字体、键盘弹出和导航切换 |
| Android 请求与保存 | [EditorModel.kt](../android/src/main/kotlin/app/share2image/android/EditorModel.kt)、[MainActivity.kt](../android/src/main/kotlin/app/share2image/android/MainActivity.kt) | 连续分享不同歌曲、旋转屏幕、取消选色、相册和分享失败 |
| 安装与卸载 | [Share2Image.iss](../installer/Share2Image.iss) | 安装路径、重复安装、相似目录、安装前已有 PATH 项、卸载后其他路径保留 |

两端把网络和绘图放在后台。Windows 取消上一次协程，并确认当前预览与保存快照一致。Android 为每次换链接分配新的序号。即使按 A、B、A 的顺序连续输入，第一次 A 的响应也不能覆盖第三次输入。切换导出范围时链接序号不变，取色任务在提交结果前还要检查协程是否已取消。

Android 保存相册时使用点击时确认的图片。系统分享需要等到应用回到前台，写完缓存和打开选择器前都核对 `ShareSnapshot`。链接、外部分享会话、版式、导出范围或底色已变时，丢弃过期的弹窗请求。快照只保存辨别图片所需的字段，避免排队期间持有大位图。

Android 的[恢复规则](../android/src/main/kotlin/app/share2image/android/EditorRecovery.kt)根据已有数据决定从哪一步重试。加载失败才重新联网，取色失败复用封面，绘图失败只重新绘制预览。保存实例状态时，应用把链接、范围、歌单版式、已确认的自选底色及其规范网址存入 `Bundle`。重建时重新获取封面，收到新色板后按实际色值恢复。仅卡片模式会等切回整图再取色。原色不在色板中时回到自动推荐色，换资源会清除原选择。

## 在 Windows 上从源码构建

以下命令都在项目根目录的 PowerShell 7 中执行。先指定各自的 JDK。Android 用 17，Windows 用 21。共享模块的独立测试需要 Gradle 9.1.0 安装目录，可通过 `-GradleHome` 指定，或使用已有的 Gradle Wrapper 缓存。

### 共享模块

```powershell
pwsh -File .\tools\check-source.ps1
pwsh -File .\tools\test-source.ps1
pwsh -File .\tools\test-core.ps1 -IncludeAndroid
pwsh -File .\tools\test-core.ps1 -Online
```

`check-source.ps1` 按项目现有排版检查 Kotlin 具名函数的中文 KDoc、PowerShell 与 Inno Setup 函数的相邻中文注释以及 Android 主题规范。`test-source.ps1` 用独立样例验证同行标注、接口方法和缺失说明。注释是否正确解释了实现仍需人工审阅。

`test-core.ps1` 默认离线运行。`-IncludeAndroid` 同时检查 Android 的分阶段重试、主题、选色恢复和分享快照，无需 Android SDK。`-Online` 还会读取两首歌曲、一张专辑和一个公开歌单。可选参数 `-ReferencePng` 接受原始 380 × 652 参考截图，测试会按固定坐标读取 288 × 288 封面并核对全部六个候选色。截图不随源码分发。

### Windows

准备 JDK 21、Gradle 9.1.0 和系统自带的 tar.exe。首次构建需要访问 Maven 仓库，首次生成安装包还会下载锁定版本的 Inno Setup 及中文翻译，脚本会做 SHA-256 校验。已备好缓存时，两条构建命令都支持 `-Offline`。

```powershell
pwsh -File .\windows\build.ps1
pwsh -File .\tools\test-windows.ps1 -Online
pwsh -File .\tools\package-windows.ps1
pwsh -File .\tools\test-packaging.ps1 -Compile
```

第一步运行 JUnit 测试，使用 jlink、jpackage 生成免安装目录，并把本次构建的相对路径和 SHA-256 写入 `.build/windows/installer-files.json`。第二步在独立子进程中验证退出码、中文路径、输出尺寸和重名处理，不改个人设置。

第三步只把清单内校验通过的程序文件及许可证目录打入 `dist/Share2Image-Setup.exe`。若缺少清单或程序文件有改动，请重新运行第一步。第四步用隔离样例验证额外图片和其他文件不会入包，并检查文件缺失、内容变更和越界路径。省略 `-Compile` 可在没有 Inno Setup 缓存时单独测试清单。安装时可选择注册用户 PATH。卸载只移除安装器曾添加的目录，不清理导出的图片和个人设置。

### Android

准备 JDK 17、Android SDK Platform 36、Build-Tools 36.0.0 和 Platform-Tools。设置 `ANDROID_HOME`，或者传入 `-SdkPath`。默认通过 Gradle Wrapper 9.1.0 访问官方仓库，必要时可传 `-UseAliyun`。使用离线缓存时要保持相同仓库选项。

```powershell
pwsh -File .\tools\android-build.ps1 -Lint
```

主包输出到 `dist/Share2Image.apk`，最低 API 29。脚本检查签名、文件对齐、启动入口、分享类型和 FileProvider。调试密钥位于本机 `.build/android/android-user`，请勿放入源码包。重新生成密钥会导致旧测试包无法直接覆盖安装。

### 可选的 Android 设备回归

[设备测试](../android/src/androidTest/kotlin/app/share2image/android/ShareImageTest.kt) 通过独立的 Instrumentation 包执行。它使用固定网页和测试位图，校验三类资源、版式切换、四种输出尺寸、取色、PNG 解码、透明圆角、头像和缩略图、模拟相册写入和失败撤销、FileProvider 读取。它还模拟断网和取色失败，检查绘图重试时的下载次数，并用新建的编辑器从 `Bundle` 恢复选色和歌单版式。测试不访问真实 Spotify，不向个人相册写文件。系统实际回收进程、真实网络、系统选择器与相册显示仍需手工测试。

以下命令仅用于已明确选定的测试机或模拟器。让两个 APK 使用同一调试密钥。在已配置 JDK 和 SDK 的 PowerShell 中执行，若首次使用镜像构建则给 Gradle 加上 `-PuseAliyun=true`。

```powershell
$env:ANDROID_USER_HOME = (Resolve-Path .build/android/android-user).Path
.\android\gradlew.bat -p android assembleDebug assembleDebugAndroidTest
adb install -r android/build/outputs/apk/debug/Share2Image-debug.apk
adb install -r android/build/outputs/apk/androidTest/debug/Share2Image-debug-androidTest.apk
adb shell am instrument -w app.share2image.android.test/app.share2image.android.ShareImageTest
```

## 维护约定

- 新增的函数在定义处写中文说明，指出它解决什么问题、输入输出是什么，以及哪些失败需要调用者处理。复杂的分支在附近补充理由。
- 改动网络代码时保留 HTTPS、域名校验、大小限制、取消和超时逻辑。停止导出时清除旧图，并给出可以采取行动的提示。
- Android 的交互组件统一使用 `androidx.compose.material3`。界面颜色、字体和形状来自 MaterialTheme。封面色映射到局部主题，不改变应用的动态色。
- 双端共用的 jsoup 固定为 1.21.2。升级时同步调整 Gradle、构建校验值和测试脚本。SDK、构建缓存、私钥与生成的安装包都不放入源码版本库。
