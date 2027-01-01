#Requires -Version 7.0
<#
.SYNOPSIS
    在 Windows 交互桌面上测试已打包的 Share2Image 窗口。可加 -Screenshots 保存本次窗口的 PNG。
.DESCRIPTION
    使用独立程序副本和空白配置，跳过首次启动示例。只向测试窗口发送 Win32 消息，不操作鼠标。
    确认窗口进程从副本根目录加载 Windows App Runtime。传入 -Verbose 可查看模块实际路径。
    失败时在 .build/qa/window-failure-* 保留阶段、退出状态、进程输出和可用的 JVM 崩溃日志。
#>
[CmdletBinding()]
param([switch] $Screenshots, [string] $Image)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$source = if ($Image) { (Get-Item -LiteralPath $Image).FullName } else { Join-Path $root 'dist/windows/Share2Image' }
if (!(Test-Path -LiteralPath "$source/Share2Image.exe" -PathType Leaf)) { throw '请先运行 windows/build.ps1。' }
if (![Environment]::Is64BitProcess) { throw '请用 64 位 PowerShell 检查 x64 窗口进程的模块。' }
Add-Type -Path "$PSScriptRoot/WindowTest.cs"
if ($Screenshots) { Add-Type -AssemblyName System.Drawing }

$id = [Guid]::NewGuid().ToString('N')
$qa = [IO.Path]::GetFullPath((Join-Path $root '.build/qa'))
$run = Join-Path $qa "window-$id"
$shots = Join-Path $qa "screenshots-$id"
$copy = Join-Path $run 'Share2Image'
$exe = Join-Path $copy 'Share2Image.exe'
$localData = Join-Path $run 'local'
$launcher = $app = $window = $null
$stdout = $stderr = $null
$diagnostics = $null
$phase = '启动'
$clock = [Diagnostics.Stopwatch]::StartNew()
$required = @('Microsoft.WindowsAppRuntime.dll', 'Microsoft.UI.Windowing.dll', 'Microsoft.UI.Windowing.Core.dll', 'CoreMessagingXP.dll',
    'Microsoft.UI.Input.dll', 'Microsoft.Internal.FrameworkUdk.dll')

# jpackage 启动器和真正持有窗口的子进程使用同一个副本路径，其他同名程序不参与测试。
function Get-ShareImageWindowProcess {
    Get-Process -Name Share2Image -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $exe }
}

# 同名库可能从多个目录加载，逐个核对路径后再统计必需项。系统框架包内其他模块也不可混用。
function Assert-ShareImageRuntime([string[]] $paths) {
    $loaded = @()
    foreach ($path in $paths) {
        $name = [IO.Path]::GetFileName($path)
        if ($name -like '*WindowsAppRuntime*Bootstrap*.dll') { throw "窗口仍加载了引导库 $path" }
        if ($name -notin $required -and $name -notin $bundled -and
                $path -notmatch '[\\/]Microsoft\.Windows\.?AppRuntime[._\\/-]') { continue }
        Write-Verbose "运行时模块 $path"
        if ([IO.Path]::GetFullPath($path) -ne (Join-Path $copy $name)) { throw "窗口使用了副本根目录外的运行时模块 $path" }
        $loaded += $name
    }
    foreach ($name in $required) {
        if ($name -notin $loaded) { throw "窗口进程未加载 $name。已加载的运行时模块为 $loaded" }
    }
    Write-Output "通过 Windows App Runtime 加载路径检查，模块位于 $copy，未加载 Bootstrap。"
}

# PrintWindow 只读取本次窗口，遮挡窗口的其他程序不会出现在图片中。
function Save-ShareImageWindow([string] $name) {
    $r = $window.Bounds()
    $bitmap = [Drawing.Bitmap]::new(($r.Right - $r.Left), ($r.Bottom - $r.Top))
    try {
        $graphics = [Drawing.Graphics]::FromImage($bitmap)
        try {
            $dc = $graphics.GetHdc()
            try { $window.Capture($dc) } finally { $graphics.ReleaseHdc($dc) }
        } finally { $graphics.Dispose() }
        $bitmap.Save((Join-Path $shots "$name.png"), [Drawing.Imaging.ImageFormat]::Png)
    } finally { $bitmap.Dispose() }
}

# 检查退出码，正常退出但未完成测试也算失败，不能直接认定程序崩溃。
function Assert-ShareImageRunning([string] $stage) {
    if (!$app.HasExited) { return }
    $code = $app.ExitCode
    if ($code -eq 0) { throw "$stage 测试未完成，窗口进程已提前退出（退出码 0）。" }
    throw "$stage 窗口进程异常退出，退出码 $code (0x$($code.ToString('X8')))！"
}

# 等待系统动画与标题栏布局同步。首次启动较慢时也要等到实际命中区就绪。
function Assert-ShareImageWindow([string] $name, [int] $command = 0) {
    $script:phase = $name
    Assert-ShareImageRunning $name
    if ($command) { $window.Command($command) }
    if ($name -eq 'narrow') { $window.Narrow() }
    Start-Sleep -Milliseconds 800
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($true) {
        Assert-ShareImageRunning $name
        try {
            $result = $window.Inspect(($name -eq 'maximized'), ($name -eq 'minimized'), ($name -eq 'narrow'))
            break
        } catch {
            if ($timer.Elapsed.TotalSeconds -gt 8) { throw "$name 检查失败。$_" }
            Start-Sleep -Milliseconds 200
        }
    }
    Write-Output "$name  $result"
    if ($Screenshots -and $name -in 'normal', 'maximized', 'narrow') {
        Start-Sleep -Milliseconds 400
        Save-ShareImageWindow $name
    }
}

[void](New-Item -ItemType Directory -Path $run)
$oldDpi = [ShareImageWindowTest]::SetThreadDpiAwarenessContext(-4)
try {
    if ($oldDpi -eq [IntPtr]::Zero) { throw '无法启用按显示器计算的 DPI 坐标。' }
    if ($Screenshots) {
        [void](New-Item -ItemType Directory -Path $shots)
        Write-Output "截图目录 $shots"
    }
    Copy-Item -LiteralPath $source -Destination $copy -Recurse
    $bootstrap = Get-ChildItem -LiteralPath $copy -Recurse -File -Filter '*WindowsAppRuntime*Bootstrap*.dll'
    if ($bootstrap) { throw "自包含目录仍有引导库 $($bootstrap.FullName)" }
    $bundled = @(Get-ChildItem -LiteralPath $copy -File -Filter '*.dll' | Select-Object -ExpandProperty Name)
    foreach ($name in $required) {
        if ($name -notin $bundled) { throw "程序根目录缺少 $name。" }
    }
    [void](New-Item -ItemType Directory -Path "$localData/Share2Image")
    [void](New-Item -ItemType File -Path "$localData/Share2Image/gui.launched")
    $start = [Diagnostics.ProcessStartInfo]::new($exe)
    $start.UseShellExecute = $false
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    $start.StandardOutputEncoding = $start.StandardErrorEncoding = [Text.Encoding]::UTF8
    $start.WorkingDirectory = $copy
    $start.Environment['LOCALAPPDATA'] = $localData
    # 仅测试进程使用系统基础搜索路径，避免从开发机 PATH 中找到额外的 SDK 或工具链 DLL。
    $start.Environment['PATH'] = "$env:SystemRoot\System32;$env:SystemRoot"
    $start.WindowStyle = [Diagnostics.ProcessWindowStyle]::Hidden
    $clock.Restart()
    $launcher = [Diagnostics.Process]::Start($start)
    # 同时排空两个输出管道，避免测试副本因日志写满而卡住。
    $stdout = $launcher.StandardOutput.ReadToEndAsync()
    $stderr = $launcher.StandardError.ReadToEndAsync()
    for ($i = 0; $i -lt 150; $i++) {
        Start-Sleep -Milliseconds 200
        $app = Get-ShareImageWindowProcess | Where-Object {
            $_.MainWindowTitle -ceq 'Share2Image' -and $_.MainWindowHandle -ne [IntPtr]::Zero
        } | Select-Object -First 1
        if ($app) { break }
        if ($launcher.HasExited) { throw "启动器提前退出，退出码 $($launcher.ExitCode)。" }
    }
    if (!$app) { throw '30 秒内未找到测试副本的主窗口。' }
    # 在窗口关闭前持有进程句柄，退出后仍可核对这个子进程的退出码。
    [void]$app.Handle
    $phase = '等待首次绘制'
    Write-Verbose "启动器 PID=$($launcher.Id)，窗口 PID=$($app.Id)，发现窗口耗时 $($clock.ElapsedMilliseconds) ms"
    $window = [ShareImageWindowTest]::new($app.MainWindowHandle, $app.Id)
    Start-Sleep -Milliseconds 1300
    Assert-ShareImageWindow normal
    Assert-ShareImageRuntime $window.LoadedModules()
    Assert-ShareImageWindow maximized 0xf030
    Assert-ShareImageWindow restored 0xf120
    Assert-ShareImageWindow minimized 0xf020
    Assert-ShareImageWindow reopened 0xf120
    Assert-ShareImageWindow narrow
    Assert-ShareImageRuntime $window.LoadedModules()
    $phase = '系统关闭'
    $window.Command(0xf060)
    foreach ($process in $app, $launcher) {
        if (!$process.WaitForExit(10000) -or $process.ExitCode -ne 0) {
            throw "系统关闭后进程 $($process.Id) 未正常退出。"
        }
    }
    Write-Output "系统关闭通过，窗口进程 $($app.Id) 与启动器 $($launcher.Id) 均已正常退出。"
} catch {
    # 清理副本之前记录原始退出状态，避免将清理动作误判为崩溃。
    $failure = $_
    try {
        $diagnostics = (New-Item -ItemType Directory -Path (Join-Path $qa "window-failure-$id")).FullName
        $report = @(
            "时间=$(Get-Date -Format o) 阶段=$phase 耗时=$($clock.ElapsedMilliseconds) ms"
            $failure.Exception.Message
            $failure.ScriptStackTrace
            foreach ($process in $app, $launcher) {
                if (!$process) { continue }
                if ($process.HasExited) {
                    "PID=$($process.Id) 退出码=$($process.ExitCode) (0x$($process.ExitCode.ToString('X8')))"
                } else {
                    $process.Refresh()
                    "PID=$($process.Id) 仍在运行，当前主窗口句柄=$($process.MainWindowHandle)"
                }
            }
        )
        $report | Set-Content -LiteralPath "$diagnostics/status.txt" -Encoding utf8
        Write-Warning "窗口测试失败，诊断目录 $diagnostics"
    } catch {
        Write-Warning "无法完整保存窗口诊断信息：$_"
    }
    throw $failure
} finally {
    if ($oldDpi -ne [IntPtr]::Zero) { [void][ShareImageWindowTest]::SetThreadDpiAwarenessContext($oldDpi) }
    # 即便断言失败也只回收本次随机路径下的副本。先正常关闭，卡住时再结束该副本。
    if ($window -and !$app.HasExited -and $app.MainWindowHandle -ne [IntPtr]::Zero) {
        try { $window.Command(0xf060) } catch { Write-Warning $_ }
        [void]$app.WaitForExit(5000)
    }
    if ($launcher) {
        [void]$launcher.WaitForExit(2000)
        foreach ($left in Get-ShareImageWindowProcess) {
            if (!$left.HasExited -and $left.Path -eq $exe) { $left.Kill(); [void]$left.WaitForExit(5000) }
        }
        [void]$launcher.WaitForExit(2000)
        $launcher.Dispose()
    }
    if ($app) { $app.Dispose() }
    # 只有启动器和窗口进程都释放句柄后才能读到管道末尾。
    if ($diagnostics) {
        try {
            foreach ($stream in 'stdout', 'stderr') {
                $task = if ($stream -eq 'stdout') { $stdout } else { $stderr }
                if (!$task) { continue }
                if (!$task.Wait(2000)) { Write-Warning "$stream 读取超时"; continue }
                $task.Result | Set-Content -LiteralPath "$diagnostics/$stream.txt" -Encoding utf8
            }
            if (Test-Path -LiteralPath $copy) {
                Get-ChildItem -LiteralPath $copy -File -Filter 'hs_err_pid*.log' |
                    Copy-Item -Destination $diagnostics
            }
        } catch { Write-Warning "无法保存进程输出：$_" }
    }
    # 完整路径与本次新建目录必须一致，禁止递归清理指向其他位置的目录链接。
    $target = Get-Item -LiteralPath $run
    if ($target.FullName -ne (Join-Path $qa "window-$id") -or $target.LinkType) { throw '测试目录已变化，停止清理。' }
    Remove-Item -LiteralPath $target.FullName -Recurse -Force
}
