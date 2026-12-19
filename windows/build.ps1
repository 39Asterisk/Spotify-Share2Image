# Windows 本地构建。使用 PowerShell 7、JDK 21 和 Gradle 9.1，不需要安装 Android SDK。
[CmdletBinding()]
param(
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Gradle,
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$build = Join-Path $root '.build/windows'
$dist = Join-Path $root 'dist/windows'
. (Join-Path $root 'installer/ImageFiles.ps1')

# 每个原生工具独立检查退出码，失败时不发布部分构建结果。
function Invoke-CheckedBuild([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "构建失败（$LASTEXITCODE）：$Program" }
}

# 自动寻找本机已安装的 Gradle，允许通过 -Gradle 指定其他安装路径。
if (-not $Gradle) {
    $Gradle = (Get-Command gradle.bat -ErrorAction SilentlyContinue).Source
    if (-not $Gradle) {
        $Gradle = (Get-ChildItem (Join-Path $HOME '.gradle/wrapper/dists/gradle-9.1.0-bin') -Filter gradle.bat -File -Recurse |
            Select-Object -First 1).FullName
    }
}
if (-not $Gradle) { throw '请安装 Gradle 9.1 或指定 -Gradle 路径。' }
if (-not $PSBoundParameters.ContainsKey('Jdk') -and $env:JAVA_21) { $Jdk = $env:JAVA_21 }
if (-not $Jdk -or -not (Test-Path -LiteralPath "$Jdk/bin/jpackage.exe")) { throw '请指定完整 JDK 21 的路径。' }

$previousJdk = $env:JAVA_HOME
$previousGradle = $env:GRADLE_USER_HOME
try {
    $env:JAVA_HOME = $Jdk
    $env:GRADLE_USER_HOME = Join-Path $build 'gradle'
    $gradleArgs = @('-p', $PSScriptRoot, '--project-cache-dir', "$build/project", '--console=plain', 'test', 'stageWindows')
    if ($Offline) { $gradleArgs += '--offline' }
    Invoke-CheckedBuild $Gradle $gradleArgs

    # 在独立临时目录中生成自带运行时，保留 HTTPS、Windows 系统代理、中文编码及字体支持。
    $run = Join-Path $build ([guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $run -Force | Out-Null
    $modules = 'java.base,java.desktop,java.logging,java.xml,java.naming,java.management,java.net.http,java.sql,jdk.charsets,jdk.crypto.ec,jdk.crypto.mscapi,jdk.unsupported,jdk.localedata'
    Invoke-CheckedBuild "$Jdk/bin/jlink.exe" @(
        '--add-modules', $modules, '--include-locales=en,zh,zh-Hans,zh-Hant',
        '--strip-debug', '--no-header-files', '--no-man-pages', '--compress=zip-6', '--output', "$run/runtime"
    )
    # jpackage 的 Windows 启动器只接受数字版本，设置页保留 ProjectInfo 中的完整标签。
    Invoke-CheckedBuild "$Jdk/bin/jpackage.exe" @(
        '--type', 'app-image', '--name', 'Share2Image', '--app-version', '1.0.0',
        '--dest', $run, '--input', "$build/app/input", '--main-jar', 'Share2Image.jar',
        '--main-class', 'app.share2image.windows.DesktopKt', '--runtime-image', "$run/runtime",
        '--icon', "$PSScriptRoot/packaging/Share2Image.ico",
        '--add-launcher', "ssti=$PSScriptRoot/packaging/cli.properties",
        '--java-options', '-Djava.net.useSystemProxies=true',
        '--java-options', '-Dfile.encoding=UTF-8',
        '--java-options', '-Dskiko.library.path=$APPDIR'
    )
    # 在临时目录中完成本地 WinRT 部署，安装包和便携版使用同一份最终文件清单。
    & "$PSScriptRoot/deploy-runtime.ps1" -Image "$run/Share2Image" -Offline:$Offline
    Save-ShareImageManifest "$run/Share2Image" "$run/installer-files.json"

    # 只替换本项目上次生成的完整应用。旧版本退回构建目录，用户的图片和设置不受影响。
    New-Item -ItemType Directory -Path $dist -Force | Out-Null
    $target = Join-Path $dist 'Share2Image'
    if (Test-Path -LiteralPath $target) {
        $old = Get-Item -LiteralPath $target
        if ($old.LinkType -or $old.FullName -ne [IO.Path]::GetFullPath($target) -or
            -not (Test-Path -LiteralPath "$target/app/Share2Image.jar") -or
            -not (Test-Path -LiteralPath "$target/ssti.exe")) {
            throw "这个目录不属于已生成的 Share2Image 应用，已保护：$target"
        }
        Move-Item -LiteralPath $old.FullName -Destination "$run/previous"
    }
    try {
        Move-Item -LiteralPath "$run/Share2Image" -Destination $target
    } catch {
        if (Test-Path -LiteralPath "$run/previous") { Move-Item -LiteralPath "$run/previous" -Destination $target }
        throw
    }
    [IO.File]::Move("$run/installer-files.json", "$build/installer-files.json", $true)
    Write-Host "Windows 成品目录：$target"
} finally {
    $env:JAVA_HOME = $previousJdk
    $env:GRADLE_USER_HOME = $previousGradle
}
