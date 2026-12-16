# 构建和维护指南

[返回使用说明](../README.md) · [验收清单](../spec/acceptance.json) · [第三方组件](../licenses/NOTICES.md)

## 先看一次导出经过的代码

1. [Spotify.parse](../core/src/main/kotlin/app/share2image/core/Spotify.kt) 从一段分享文本中找出唯一网址，校验 HTTPS、主机和路径，返回区分大小写的 22 位曲目 ID。收到两个网址时直接报错。原链接的跟踪参数不会被发送给 Spotify。
2. [PublicHttp](../core/src/main/kotlin/app/share2image/core/PublicHttp.kt) 重新构建分享页地址，只下载 HTML 头部。解压后网页上限为 1 MiB，图片上限为 8 MiB。连接、读取和总耗时都有检查。每次跟随跳转前都会重新校验目标地址。
3. `TrackLoader` 通过 jsoup 读取 `og:title`、`music:musician_description` 和 `og:image` 等字段。先保留多位艺人的顺序，再考虑描述字段中的艺人名。网页若给出 `og:url`，它必须与输入歌曲一致。字段缺失或来源不可信时停止。这里没有使用登录凭据或音频接口。
4. 需要底图时，把封面等比缩到最长边至多 512 像素，交给 [Palette](../core/src/main/kotlin/app/share2image/core/Palette.kt)。每 10 个像素采样一次，忽略低透明度及接近纯白的样本。每个 RGB 通道保留 5 位，用改进的中位切分法提取最多 6 个代表色。以 `(299R + 587G + 114B) / 1000` 表示亮度，选择最接近 57 的候选色。单色封面保留原色，完全透明的封面拒绝导出。
5. [Geometry](../core/src/main/kotlin/app/share2image/core/Geometry.kt) 统一规定外框、内卡、封面、文字区域和标志的位置。整图的内卡左上角为 (63, 312)，仅卡片以 (0, 0) 为原点。两端按可用高度调整字阶，排不下完整文字时会提示。Windows 预览和保存复用同一份 PNG，Android 预览和保存使用同一张位图。
6. [Windows 保存逻辑](../windows/src/main/kotlin/app/share2image/windows/Storage.kt) 在目标目录写临时文件，再用不覆盖的方式移动到最终文件名。若重名，继续尝试带编号的新文件名。[Android 保存逻辑](../android/src/main/kotlin/app/share2image/android/ImageOutput.kt) 使用 MediaStore 待发布记录。编码完成才发布，失败时撤销记录。分享走私有缓存和 FileProvider，仅临时授予读取权限。

### 修改某项功能时从哪里开始

| 要修改的内容 | 代码位置 | 建议回归检查 |
| --- | --- | --- |
| 接入新的分享字段 | [Spotify.kt](../core/src/main/kotlin/app/share2image/core/Spotify.kt) | 先在 [CoreChecks.kt](../core/src/test/kotlin/app/share2image/core/CoreChecks.kt) 中构造缺字段、字符实体和合作艺人页面，再验证真实歌曲 |
| 图片位置和排版 | [Geometry.kt](../core/src/main/kotlin/app/share2image/core/Geometry.kt)、两端的 Artwork.kt、Windows Credits.kt | 同时导出两种尺寸，检查圆角、中文和长标题 |
| 桌面交互与 CLI | [Windows 模块说明](../windows/README.md) | 检查快速换歌、导出期间换歌、设置保存后重启、并发重名写入 |
| Android 交互 | [ShareEditor.kt](../android/src/main/kotlin/app/share2image/android/ShareEditor.kt)、[MakePage.kt](../android/src/main/kotlin/app/share2image/android/MakePage.kt)、[EditorPanels.kt](../android/src/main/kotlin/app/share2image/android/EditorPanels.kt) | 深浅色、动态色、窄屏及大字体、键盘弹出和导航切换 |
| Android 请求与保存 | [EditorModel.kt](../android/src/main/kotlin/app/share2image/android/EditorModel.kt)、[MainActivity.kt](../android/src/main/kotlin/app/share2image/android/MainActivity.kt) | 连续分享不同歌曲、旋转屏幕、取消选色、相册和分享失败 |
| 安装与卸载 | [Share2Image.iss](../installer/Share2Image.iss) | 安装路径、重复安装、相似目录、安装前已有 PATH 项、卸载后其他路径保留 |

两端把网络和绘图放在后台。Windows 取消上一次协程，并确认当前预览与保存快照一致。Android 还会给每次切歌分配新的序号。即使按 A、B、A 的顺序连续输入，第一次 A 的响应也不能覆盖第三次输入。

## 在 Windows 上从源码构建

以下命令都在项目根目录的 PowerShell 7 中执行。先指定各自的 JDK。Android 用 17，Windows 用 21。共享模块的独立测试需要 Gradle 9.1.0 安装目录，可通过 `-GradleHome` 指定，或使用已有的 Gradle Wrapper 缓存。

### 共享模块

```powershell
pwsh -File .\tools\check-source.ps1
pwsh -File .\tools\test-core.ps1
pwsh -File .\tools\test-core.ps1 -Online
```

前两条命令分别检查中文函数说明和 Android 主题规范、共享模块离线功能。第三条命令还会获取 Adele 和 Rick Astley 两首歌的分享信息及封面。可选参数 `-ReferencePng` 接受原始 380 × 652 参考截图，测试会按固定坐标读取 288 × 288 封面并核对全部六个候选色。截图不随源码分发。

### Windows

准备 JDK 21、Gradle 9.1.0 和系统自带的 tar.exe。首次构建需要访问 Maven 仓库，首次生成安装包还会下载锁定版本的 Inno Setup 及中文翻译，脚本会做 SHA-256 校验。已备好缓存时，两条构建命令都支持 `-Offline`。

```powershell
pwsh -File .\windows\build.ps1
pwsh -File .\tools\test-windows.ps1 -Online
pwsh -File .\tools\package-windows.ps1
```

第一步运行 JUnit 测试，使用 jlink、jpackage 把所需运行库和两个入口放入 `dist/windows/Share2Image`。第二步在独立子进程中验证退出码、中文路径、输出尺寸和重名处理，不改个人设置。第三步生成 `dist/Share2Image-Setup.exe`。安装时可选择注册用户 PATH。卸载只移除安装器曾添加的目录，不清理导出的图片和个人设置。

### Android

准备 JDK 17、Android SDK Platform 36、Build-Tools 36.0.0 和 Platform-Tools。设置 `ANDROID_HOME`，或者传入 `-SdkPath`。默认通过 Gradle Wrapper 9.1.0 访问官方仓库，必要时可传 `-UseAliyun`。使用离线缓存时要保持相同仓库选项。

```powershell
pwsh -File .\tools\android-build.ps1 -Lint
```

主包输出到 `dist/Share2Image.apk`，最低 API 29。脚本检查签名、文件对齐、启动入口、分享类型和 FileProvider。调试密钥位于本机 `.build/android/android-user`，请勿放入源码包。重新生成密钥会导致旧测试包无法直接覆盖安装。

### 可选的 Android 设备回归

[设备测试](../android/src/androidTest/kotlin/app/share2image/android/ShareImageTest.kt) 通过独立的 Instrumentation 包执行。它使用固定网页和测试位图，校验中文与 HTML 实体、取色、PNG 解码、两种输出尺寸、透明圆角、模拟相册写入和失败撤销、FileProvider 读取。它不访问真实 Spotify，不向个人相册写文件。实际网络、系统选择器与相册显示仍需手工测试。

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
