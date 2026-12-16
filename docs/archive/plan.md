# Spotify-Share2Image 早期方案存档

这份设计稿保留了早期的素材目录提议。当前版本直接读取 Spotify 歌曲分享信息。请以[项目说明](../../README.md)和[维护指南](../implementation.md)为准。

一条 Spotify 歌曲链接生成一张 PNG。默认导出从封面取色的 1080 × 1920 竖图，选择「仅卡片」则输出 954 × 1296 的内卡。Windows 支持窗口与命令行，Android 支持系统分享与粘贴。以下为实现计划。

## 模块边界

建议用 Gradle 管理各模块。共享核心只处理数据和布局，平台负责文件访问、测量、绘制与保存。

```text
core/                 Kotlin/JVM，共享链接解析、素材校验、内卡与外层布局
core/palette/         纯 Kotlin，从 sRGB 像素提取候选色并推荐底色
sources/local/        读取本地曲目信息与封面，验证 ID 和文件
sources/catalog/      可选的授权素材目录，按 ID 查询，处理超时和限流
render/android/       Compose 离屏绘制，输出 PNG
render/desktop/       Skiko 离屏绘制，窗口与命令行共用
apps/android/         Jetpack Compose Material 3、Intent、MediaStore
apps/windows/         Compose Desktop 窗口、文件对话框、预览
apps/cli/             ssti.exe 入口、标准流与进程退出码
packaging/windows/    jpackage 启动器、安装包、用户 PATH
spec/                 双端共享的验收样例
```

## 输入与素材

1. `LinkParser` 从分享文案提取 HTTPS 链接。GUI 遇到多个不同曲目时要求用户选择其一，命令行只接受单个完整 URL。按 URL 组件核对主机必须恰为 `open.spotify.com`，路径为 `/track/{id}`，兼容末尾斜杠和 `/intl-xx/track/{id}`。首版接受 22 位大小写敏感的 ASCII 字母或数字，拒绝其他资源、短链和非预期端口。
2. 用曲目 ID 构造规范链接。忽略片段、`si` 和 `utm_*`。对 `sci` 的值解码一次，仅在匹配 `spotify:card-config:{id}` 时在内存保留引用。该引用不决定底色，也不影响合法曲目的识别。日志只记录必要的状态与错误码。
3. `AssetSource` 按曲目 ID 查找本地素材包，再查询已启用的授权目录。歌名、艺人和专辑封面须匹配同一曲目版本，且允许本次导出。公开 API 仅允许在线展示的内容不写入本地素材包。切换歌曲时取消旧请求，防止旧结果覆盖新预览。
4. `LayoutPlanner` 校验素材和文字边界，先生成与背景无关的内卡布局。按本次选择决定是否调用 `PaletteExtractor`。`PngRenderer` 将内卡单独绘制或居中合成到外层画布。预览等比显示同一渲染结果。`ExportSink` 在保存前复核使用范围，完成后返回文件路径或内容 URI。

需要在线集成时先核查 [Spotify 接入层级](https://developer.spotify.com/personal/documentation/web-api/concepts/access-tiers)。原生端登录采用 [Authorization Code + PKCE](https://developer.spotify.com/personal/documentation/web-api/concepts/authorization-code-pkce-flow)，不在程序中内置 Client Secret。登录本身不授予复制权限。

### 本地素材包

Windows 在设置页选择素材根目录，默认使用 `%LOCALAPPDATA%\Share2Image\assets`。窗口和命令行共用此目录。Android 通过系统文件选择器导入到应用私有目录。按 `<根>/<trackId>/track.json` 查找，以下为虚构测试数据。

```json
{
  "schemaVersion": 1,
  "trackId": "0000000000000000000001",
  "title": "雨后车站",
  "artists": ["示例乐队"],
  "cover": "cover.png",
  "source": "自制测试素材"
}
```

素材清单只描述文件。来源适配器根据实际许可核对用途和有效期。导入时验证曲目 ID、文件类型、解码尺寸和路径，拒绝越出包目录的引用。仅在用户明确保存时复用自备素材。

### 导出状态

状态由链接解析和实际素材检查结果驱动，用户无需手动选择素材状态。

| 状态 | 界面 | 命令行 |
| --- | --- | --- |
| 查询中 | 暂时禁用导出并显示进度 | 各来源设独立超时 |
| 就绪 | 可选色、预览和导出 | 写入一张 PNG |
| 缺少素材 | 导出置灰，列出缺失字段，提供「补充素材」入口 | 说明缺少的字段 |
| 仅可预览 | 导出置灰，解释使用限制 | 报告限制，不保存图片 |
| 查询失败 | 导出置灰，保留重试入口 | 说明失败原因和能否重试 |

## 底色与排版

### 自动取色

参考 [icyhy/color_analyzer 的原生 JS 入口](https://github.com/icyhy/color_analyzer/blob/master/public/index_vanilla.html#L291-L350)，其中调用 Color Thief 2.3.0 的 `getPalette(image, 6)`。参照 [Color Thief 的中位切分实现](https://github.com/lokesh/color-thief/blob/v2.3.0/src/color-thief.js)，在双端共享的 Kotlin 层实现取色。推荐色排序和单色处理由本项目定义。

1. **输入**。仅分析有权用于取色与导出的专辑封面。使用封面原始图像，排除界面、文字、外框和既有底色。转为非预乘 sRGB，统一方向。长边超过 512 像素时等比缩小到 512，小图不放大。仅卡片直接跳过。
2. **色板**。忽略透明度低于 125/255 的像素。可见像素只有一种颜色时直接保留原色。其余图片按行展开，每 10 个像素采样一次，忽略三个通道均大于 250 的近白点，使用中位切分量化。去重后最多保留 6 色，数量不足不补固定色。若采样为空，使用所有可见像素的 RGB 均值，通道四舍五入。全透明封面视为无效素材。
3. **推荐**。以原截图外层背景实测亮度为参考，对每个候选按 `abs(299R + 587G + 114B − 57000)` 排序，最小者优先，同分按原色板顺序。目标亮度 57 来自参考图，选出的色值完全来自封面。保留原色相和饱和度，不另加固定色或强制染色。
4. **切换与缓存**。默认选推荐色，用户可点其他候选或重新选择「自动取色」。同一首歌切到「仅卡片」再切回时恢复上一次选择。换歌后清空选色，仅按封面内容摘要与取色算法版本复用本次会话内的合规结果。过时的异步结果不得覆盖新曲目和仅卡片状态。
5. **异常**。封面缺失、全透明或无法解码时提示补充有效封面。若封面可导出但不允许分析，关闭自动取色并提供「仅卡片」。命令行请求整图失败时报告原因，不能悄悄切换输出尺寸。核查来源时参见 [Spotify 开发者政策](https://developer.spotify.com/policy)。

**样例核对**。现有参考截图为 380 × 652，从左上角 `(44,126)` 起仅取 288 × 288 的专辑图区域进行分析。使用 Color Thief 2.3.0 得到 `#A2A3A6`、`#1A1A1C`、`#67686B`、`#828488`、`#7C7C84`、`#4A4C4F`，按上述规则推荐 `#4A4C4F`。这组值只用于样例核对。用其他分辨率或版本的封面可能得到不同结果。

### 两种输出边界

去除参考截图留边，以歌曲卡左上角为原点，在 360 × 640 的逻辑画布上布局。下表是估算值，矩形依次为 `x, y, 宽, 高`。

| 元素 | 位置 | 约束 |
| --- | --- | --- |
| 深色内卡 | `21,104,318,432` | 水平、垂直居中 |
| 专辑封面 | `36,118,288,288` | 等比完整放入，不裁切或拉伸 |
| 歌名与艺人 | 左侧 36，顶部约 428、461 | 根据实际字体测量基线 |
| 标识位 | 左上角 `36,500` | 仅在适用许可明确时使用相应标识 |

按 3 倍绘制到 sRGB 画布，输出带透明通道的 `image/png`。使用同一份独立的内卡图层，不通过颜色判断边界。

| 选择 | 画布 | 合成方式 |
| --- | --- | --- |
| 自动取色或选择候选色 | 1080 × 1920 | 绘制外层底色，再在像素坐标 `(63,312)` 原尺寸放置内卡。画布外圆角透明 |
| 仅卡片 | 954 × 1296 | 将内卡左上移到 `(0,0)`，直接编码该图层，不留外边距或阴影。内卡自身的深色表面、内边距、圆角与文字保留，圆角以外透明 |

中英文使用有分发许可的字体，指定缺字回退。长歌名和多艺人优先换行，再按主题字阶调小，避免拆开组合字符与 emoji。仍溢出时明确报错，禁止静默截断。屏幕缩放和窗口尺寸不影响成图。

## Android

[早期界面示例](Android-preview.md) 展示了最初的 Compose 交互约定。实际实现位于 [Android 应用](../../android/src/main/kotlin/app/share2image/android/)。

制作页由上至下依次为居中顶栏、单行歌曲链接、预览卡及尺寸、导出范围、选色和导出操作。底部导航保留「制作」和「设置」。设置页提供跟随系统、浅色、深色三个选项，显示导出格式和保存位置。临时离开制作页时保留编辑进度，系统传入另一首歌时重置预览和选色。

| 规范 | 实现约定 |
| --- | --- |
| 组件和依赖 | 仅 Jetpack Compose 与 `androidx.compose.material3`。禁止引入旧版 Material 组件、包名、图标包或 `BottomNavigation`。图标使用本地矢量资源 |
| 动态色 | Android 12 及以上按系统深浅模式使用 `dynamicLightColorScheme` 或 `dynamicDarkColorScheme`，旧系统用内置 `lightColorScheme()`、`darkColorScheme()`。所有颜色取自 `MaterialTheme.colorScheme`，无硬编码颜色值 |
| 排版 | 只取 `MaterialTheme.typography` 中的 `titleLarge`、`bodyMedium`、`labelSmall` 等样式，禁止手填 `fontSize` |
| 形状 | 卡片使用 `MaterialTheme.shapes.large`、`extraLarge` 等，按钮沿用 M3 胶囊形状 |
| 标准组件 | `CenterAlignedTopAppBar` 绑定 `TopAppBarDefaults.exitUntilCollapsedScrollBehavior()`，`Scaffold` 接入 `nestedScroll`。底部使用 `NavigationBar` 与 `NavigationBarItem`。链接使用 `OutlinedTextField`，预览使用 `ElevatedCard`，导出范围使用 `SingleChoiceSegmentedButtonRow`。点击 `FilledTonalButton` 打开选色弹窗，点击 `ExtendedFloatingActionButton` 打开保存或分享弹窗，均使用 `ModalBottomSheet` |
| 系统栏 | 在 `onCreate` 设置内容前调用 `enableEdgeToEdge()`。列表使用 `contentPadding = innerPadding` 与 `Modifier.consumeWindowInsets(innerPadding)`。其他布局应用一次对应内边距，输入区处理软键盘遮挡 |

编辑器全局保留莫奈主题。预览下方直接切换「带底图」和「仅卡片」。带底图时可打开选色弹窗试色，选中候选色会即时更新预览。「确定」提交颜色，返回、下滑关闭、点击遮罩或「取消」都恢复已确认色。仅卡片收起选色入口并跳过底图绘制，切回时恢复同一首歌的选色。

为每个色块与预览分别嵌套局部 `MaterialTheme`，将运行时封面色映射到 `colorScheme.copy(primaryContainer = …)`，标签与选中指示沿用外层主题。组件与出图快照通过 `MaterialTheme.colorScheme` 取值。用 [Compose 绘图和文本测量](https://developer.android.com/develop/ui/compose/graphics/draw/overview) 在独立画布上排版，固定导出密度和字体缩放，界面本身仍尊重系统字号。

接收 `ACTION_SEND`、`text/plain` 和 `EXTRA_TEXT`，冷启动与 `onNewIntent` 使用同一入口。Android 10 及以上通过 `MediaStore.Images` 写入 `Pictures/Share2Image`，使用 `IS_PENDING`，失败后清除未完成记录。旧版可使用系统文档创建器。分享通过 `ACTION_SEND`、`image/png`、`content://` URI、临时读取权限和系统选择器完成。

参考 Android 官方的 [Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3)、[应用栏](https://developer.android.com/develop/ui/compose/components/app-bars)、[底部导航](https://developer.android.com/develop/ui/compose/components/navigation-bar)、[Edge-to-Edge](https://developer.android.com/develop/ui/compose/system/setup-e2e)、[Insets](https://developer.android.com/develop/ui/compose/system/material-insets)、[接收分享](https://developer.android.com/develop/ui/compose/sharing/receive)、[保存媒体](https://developer.android.com/training/data-storage/shared/media)和[发送分享](https://developer.android.com/training/sharing/send)。

## Windows

### 命令行

只接受 `ssti URL`。规范链接直接输入，无需引号。原始分享链接含 `&` 时，去掉问号及其后面的查询串，避免终端先解析特殊字符。程序收到完整 URL 时仍兼容原有两种分享格式。

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
```

Windows「设置 → 命令行 → 仅导出卡片」对应用户级设置 `cli.cardOnly`，默认关闭。开启并保存后，同一条命令改为直接导出内卡。进程不打开窗口，不读取编辑器的临时选择，不增加任何开关参数。

| 退出码 | 条件 | 进程输出 |
| --- | --- | --- |
| `0` | 导出成功 | 标准输出只写一行成品绝对路径 |
| `1` | 素材、权限、查询、排版或写入失败 | 标准错误流说明原因，不留半成品 |
| `2` | 缺少 URL、传入多余参数或链接无效 | 标准错误流给出用法与原因，不查询素材、不写文件 |

命令行写入当前工作目录，窗口使用用户选择的文件夹。文件名为 `<trackId>.song.png`，重名依次使用 `<trackId>.song-2.png`、`<trackId>.song-3.png`。先写同目录临时文件，完成后移动到目标位置，不覆盖已有文件。失败或取消时只清理本次临时文件。

### 窗口与安装

- Compose Desktop 编辑区在歌曲信息下方提供单行「歌曲链接」输入框，占满左栏可用宽度，支持直接输入、粘贴完整分享链接并自动解析。下方依次排列导出范围、封面取色和导出按钮。右侧等比预览。窗口不显示命令行底栏或命令行复选框。
- 编辑地址时立即校验。链接为空、非法或曲目 ID 改变时清除旧的歌曲信息、图片、色板与导出文件提示，取消过时查询，当前素材就绪后再启用导出。同一首歌仅分享参数改变时保留已有选色。
- 仅在缺少素材时提供补充入口，保存成功后可打开输出目录。窗口和命令行共用 [Skiko](https://github.com/JetBrains/skiko) 离屏绘制，关闭窗口不会中断命令行。
- Windows 上使用 [jpackage](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jpackage.html) 构建自带运行时的应用目录，GUI 为主启动器。为 `ssti.exe` 配置单独的控制台启动器，指定 CLI 的 `main-class` 和 `win-console=true`。
- MSI/WiX 通过 [Environment 表](https://learn.microsoft.com/en-us/windows/win32/msi/environment-table) 追加安装目录到用户 PATH。先检查同名程序，升级去重，卸载只移除自身添加的项。便携包可直接运行两个入口。

## 上线前逐项验收

1. 将 [验收样例](../../spec/acceptance.json) 接入测试执行器，检查曲目 ID、文件名、底色、退出码和错误原因。两条示例链接应匹配同一曲目，`sci` 不改变成图。
2. 使用同一套可分发素材检查两种 PNG 尺寸、透明圆角和完整封面。核对仅卡片无外边距，将其重新合成至整图同色底板，结果应与整图一致。双端关键位置误差目标为 2 个设计单位以内。覆盖纯色、黑白、近白、透明、换歌、中英文混排、长歌名、多艺人、emoji 和缺字回退。
3. Android 静态检查拒绝旧包前缀 `androidx.compose.material.`、硬编码颜色和显式字号。实机检查深浅色、莫奈切换、横屏、大字体、手势与三键导航、软键盘、TalkBack 和系统分享冷启动及热启动。
4. Windows 在干净环境安装、升级、卸载。分别在新开的 PowerShell 与 CMD 验证 `where.exe ssti`、无引号的规范链接、两种持久设置、中文目录、只读目录、重名与半途取消。验证用户原 PATH 未丢失。
5. 模拟网络超时、过期授权、仅允许展示、错配曲目、损坏图片以及快速切换歌曲，确认不会输出未获许可的素材或上一次请求的封面。
