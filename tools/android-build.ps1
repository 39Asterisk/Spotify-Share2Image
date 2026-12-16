#Requires -Version 7.0
<#
.SYNOPSIS
    在 Windows 上编译、验签并导出用于测试的 Android 安装包。
.EXAMPLE
    pwsh -File tools/android-build.ps1 -UseAliyun
.EXAMPLE
    pwsh -File tools/android-build.ps1 -SdkPath D:\Android\Sdk -Offline
.DESCRIPTION
    需要 JDK 17 和 Android SDK（Platform 36、Build-Tools 36.0.0、Platform-Tools）。
    默认使用项目的 Gradle Wrapper 9.1.0。如已安装相同版本，可用 -GradlePath 指向 gradle.bat。
    首次编译需联网。以后使用相同的仓库选项并加 -Offline，可检查构建是否能脱机复现。
#>
[CmdletBinding()]
param(
    [string] $SdkPath,
    [string] $GradlePath,
    [switch] $UseAliyun,
    [switch] $Offline,
    [switch] $Lint
)

# 任何一步失败都停止，不能把上次留下的 APK 当成新成果。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$project = Join-Path $root 'android'
$cache = Join-Path $root '.build/android'

# 查找 Android SDK。显式指定时必须用指定目录，不能悄悄换成另一套工具。
function Find-ShareImageSdk([string] $requested) {
    $candidates = if ($requested) {
        @($requested)
    } else {
        @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $cache 'sdk'),
          (Join-Path $env:LOCALAPPDATA 'Android/Sdk'))
    }
    foreach ($directory in $candidates) {
        if (!$directory) { continue }
        if (Test-Path -LiteralPath (Join-Path $directory 'platforms/android-36/android.jar') -PathType Leaf) {
            return (Resolve-Path -LiteralPath $directory).Path
        }
    }
    throw '未找到 Android SDK Platform 36。请用 Android Studio 的 SDK Manager 安装，并通过 -SdkPath 指定 SDK 根目录。'
}

# PowerShell 不会自动把原生命令的非零退出码当作错误，因此逐项检查并给出明确提示。
function Assert-ShareImageStep([string] $label, [int] $code) {
    if ($code -ne 0) { throw "$label 失败（退出码 $code）。请检查上方的错误信息。" }
}

# Gradle 优先使用 JAVA_HOME，未设置时才从 PATH 查找。用相同的顺序确认机器上安装了完整的 JDK。
$javac = if ($env:JAVA_HOME) {
    Join-Path $env:JAVA_HOME 'bin/javac.exe'
} else {
    Get-Command javac.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1
}
if (!$javac -or !(Test-Path -LiteralPath $javac -PathType Leaf)) {
    throw '找不到 Java 编译器，请安装 JDK 17，并把 JAVA_HOME 指向 JDK 根目录。'
}
$compilerVersion = & $javac -version 2>&1
Assert-ShareImageStep '检查 Java 编译器' $LASTEXITCODE
if ("$compilerVersion" -notmatch 'javac (\d+)' -or [int]$Matches[1] -lt 17) {
    throw "需要 JDK 17 或更高版本，当前检测结果为 $compilerVersion。"
}

# 先检查关键工具和本地依赖，避免下载大量 Gradle 依赖后才发现 SDK 或共享库不完整。
$sdk = Find-ShareImageSdk $SdkPath
$tools = Join-Path $sdk 'build-tools/36.0.0'
if (!$GradlePath) { $GradlePath = Join-Path $project 'gradlew.bat' }
$GradlePath = (Resolve-Path -LiteralPath $GradlePath).Path
$jsoup = Join-Path $root 'core/libs/jsoup-1.21.2.jar'
foreach ($required in @((Join-Path $tools 'aapt2.exe'), (Join-Path $tools 'apksigner.bat'),
        (Join-Path $tools 'zipalign.exe'), (Join-Path $sdk 'platform-tools/adb.exe'), $jsoup)) {
    if (!(Test-Path -LiteralPath $required -PathType Leaf)) { throw "缺少构建文件 $required" }
}
if ((Get-FileHash -LiteralPath $jsoup -Algorithm SHA256).Hash -ne 'F05496E255734759F0D4B5632DA7B24F81313147C78C69E90AD045D096191344') {
    throw '共享库 jsoup 校验失败，请恢复原始 1.21.2 文件。若主动升级，请同时更新版本和校验值。'
}

# 只为本次脚本设置环境变量。调试签名保存在工作区的缓存中，切勿分发密钥。
$previous = @{
    ANDROID_HOME = $env:ANDROID_HOME
    ANDROID_SDK_ROOT = $env:ANDROID_SDK_ROOT
    ANDROID_USER_HOME = $env:ANDROID_USER_HOME
}
try {
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    $env:ANDROID_USER_HOME = Join-Path $cache 'android-user'
    New-Item -ItemType Directory -Path $env:ANDROID_USER_HOME -Force | Out-Null

    # Android Gradle 插件负责资源编译、Kotlin 编译、打包和调试签名。
    $options = @('-p', $project, '--no-daemon', '--console=plain', 'assembleDebug')
    if ($UseAliyun) { $options += '-PuseAliyun=true' }
    if ($Offline) { $options += '--offline' }
    if ($Lint) { $options += 'lintDebug' }
    & $GradlePath @options
    Assert-ShareImageStep 'Android 编译' $LASTEXITCODE

    # 安装包的实际名字由 Gradle 决定。从元数据读取，避免文件改名后误复制旧包。
    $apkFolder = Join-Path $project 'build/outputs/apk/debug'
    $metadata = Get-Content -Raw -Encoding utf8 -LiteralPath (Join-Path $apkFolder 'output-metadata.json') | ConvertFrom-Json
    if ($metadata.applicationId -ne 'app.share2image.android' -or $metadata.elements.Count -ne 1) {
        throw '构建输出与预期的单一测试 APK 不符，请检查包名及分包配置。'
    }
    $apk = Join-Path $apkFolder $metadata.elements[0].outputFile

    # 验证 APK 签名、文件对齐，以及桌面启动入口和 Android 系统分享入口是否存在。
    & (Join-Path $tools 'apksigner.bat') verify --verbose --print-certs $apk
    Assert-ShareImageStep '安装包验签' $LASTEXITCODE
    & (Join-Path $tools 'zipalign.exe') -c -P 16 4 $apk
    Assert-ShareImageStep '安装包对齐检查' $LASTEXITCODE
    $manifest = & (Join-Path $tools 'aapt2.exe') dump xmltree $apk --file AndroidManifest.xml
    Assert-ShareImageStep '安装清单读取' $LASTEXITCODE
    foreach ($value in @('app.share2image.android.MainActivity', 'android.intent.category.LAUNCHER',
            'android.intent.action.MAIN', 'android.intent.action.SEND', 'text/plain', 'android.permission.INTERNET',
            'androidx.core.content.FileProvider', 'app.share2image.android.images')) {
        if (!($manifest -match [regex]::Escape($value))) { throw "安装清单缺少 $value" }
    }

    # 读取打包后实际生效的系统要求，防止第三方依赖意外抬高最低 Android 版本。
    $badging = & (Join-Path $tools 'aapt2.exe') dump badging $apk
    Assert-ShareImageStep 'Android 版本检查' $LASTEXITCODE
    if ($badging -notcontains "minSdkVersion:'29'" -or $badging -notcontains "targetSdkVersion:'36'") {
        throw 'APK 的最低或目标系统版本与预期不符，请检查 Gradle 配置及合并后的 AndroidManifest。'
    }

    # 先在目标目录完成临时复制并核对哈希，最后一步才发布，避免中断时留下半个 APK。
    $destination = Join-Path $root 'dist'
    New-Item -ItemType Directory -Path $destination -Force | Out-Null
    $output = Join-Path $destination 'Share2Image.apk'
    $temporary = Join-Path $destination ([IO.Path]::GetRandomFileName())
    try {
        Copy-Item -LiteralPath $apk -Destination $temporary
        $hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
        if ((Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash -ne $hash) {
            throw '复制后的 APK 与原文件校验值不一致，已停止发布。'
        }
        [IO.File]::Move($temporary, $output, $true)
        Write-Output "调试安装包 $output"
        Write-Output "SHA-256 $hash"
    } finally {
        if (Test-Path -LiteralPath $temporary -PathType Leaf) { Remove-Item -LiteralPath $temporary }
    }
} finally {
    # 即使编译失败也恢复调用者原有的 SDK 设置。
    foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process') }
}
