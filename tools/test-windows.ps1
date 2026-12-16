#Requires -Version 7.0
<#
.SYNOPSIS
    用真正的 ssti.exe 检查命令行、退出码和文件保存。传 -Online 后还会下载两次示例封面。
.DESCRIPTION
    每次测试都在新的临时目录中运行。只有子进程看到测试设置，不改当前用户 PATH 或个人配置。
#>
[CmdletBinding()]
param([switch] $Online)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $root 'dist/windows/Share2Image/ssti.exe'
$folder = Join-Path $root ('.build/qa/图片 ' + [Guid]::NewGuid().ToString('N'))
$settings = Join-Path $folder 'Share2Image/settings.properties'
[void](New-Item -ItemType Directory -Path (Split-Path -Parent $settings) -Force)
$track = '1c8gk2PeTE04A1pIDH9YMk'
$url = "https://open.spotify.com/track/$track"

# 每次都启动新进程，覆盖首次运行、保存设置以后重启和特殊路径。并行读取两个输出流，防止相互阻塞。
function Invoke-ShareImageCase([string[]] $arguments, [int] $expectedExit) {
    $info = [Diagnostics.ProcessStartInfo]::new($exe)
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.WorkingDirectory = $folder
    $info.Environment['LOCALAPPDATA'] = $folder
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.StandardOutputEncoding = [Text.Encoding]::UTF8
    $info.StandardErrorEncoding = [Text.Encoding]::UTF8
    foreach ($item in $arguments) { $info.ArgumentList.Add($item) }
    $process = [Diagnostics.Process]::Start($info)
    try {
        $output = $process.StandardOutput.ReadToEndAsync()
        $errors = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(90000)) {
            $process.Kill($true)
            throw '本次测试进程 90 秒内未退出。'
        }
        if ($process.ExitCode -ne $expectedExit) {
            throw "应返回 $expectedExit，实际 $($process.ExitCode)。$($errors.Result) $($output.Result)"
        }
        if ($expectedExit -ne 0 -and ($output.Result.Trim() -or -not $errors.Result.Trim())) {
            throw "失败时应只写入错误流。$($errors.Result) $($output.Result)"
        }
        return $output.Result.Trim()
    } finally {
        $process.Dispose()
    }
}

# 重新打开成品并抽查透明圆角、边缘与中心。此处使用规格的固定数字，避免排版改错时测试一起变。
function Assert-ShareImagePng([string] $file, [int] $width, [int] $height) {
    $image = [Drawing.Bitmap]::new($file)
    try {
        if ($image.RawFormat.Guid -ne [Drawing.Imaging.ImageFormat]::Png.Guid -or
            $image.Width -ne $width -or $image.Height -ne $height -or
            $image.GetPixel(0,0).A -ne 0 -or $image.GetPixel(($width/2),0).A -ne 255 -or
            $image.GetPixel(($width/2),($height/2)).A -ne 255) {
            throw "文件格式、尺寸、透明圆角或边缘不符合规格。$file"
        }
        Write-Output "通过 $width × $height  $file"
    } finally {
        $image.Dispose()
    }
}

# 用法错误、误传两个网址、非歌曲资源、仿冒域名均应在联网之前被拒绝。
[void](Invoke-ShareImageCase @() 2)
[void](Invoke-ShareImageCase @('-s', $url) 2)
[void](Invoke-ShareImageCase @($url, $url) 2)
[void](Invoke-ShareImageCase @($url.Replace('/track/', '/album/')) 2)
[void](Invoke-ShareImageCase @($url.Replace('.com/', '.com.example.org/')) 2)
if (Get-ChildItem -LiteralPath $folder -Filter '*.png') { throw '非法输入不应生成输出文件。' }
Write-Output '无参数、旧选项、多参数、错误资源和错误域名均已被拒绝。'

if ($Online) {
    # 不带设置时先保存整图，同一首歌切换成仅卡片后，第二个文件必须另起名字。
    Add-Type -AssemblyName System.Drawing
    $first = Invoke-ShareImageCase @($url) 0
    if ($first -ne (Join-Path $folder "$track.song.png")) { throw "输出路径有误 $first" }
    Assert-ShareImagePng $first 1080 1920
    $before = (Get-FileHash -LiteralPath $first).Hash
    Set-Content -LiteralPath $settings -Value 'cli.cardOnly=true' -Encoding utf8NoBOM
    $shared = $url + '?si=ExampleShareIdentifier&utm_source=copy-link&sci=spotify%3Acard-config%3AExampleCardConfig12345'
    $second = Invoke-ShareImageCase @($shared) 0
    if ($second -ne (Join-Path $folder "$track.song-2.png")) { throw "重名处理错误 $second" }
    Assert-ShareImagePng $second 954 1296
    if ($before -ne (Get-FileHash -LiteralPath $first).Hash) { throw '原来的图片被修改了。' }
}
# 用户配置损坏时不能悄悄生成错误尺寸。仅修改测试进程独立目录中的假设置。
Set-Content -LiteralPath $settings -Value 'cli.cardOnly=invalid' -Encoding utf8NoBOM
[void](Invoke-ShareImageCase @($url) 1)
if (Get-ChildItem -LiteralPath $folder -Filter '*.part') { throw '工作目录中仍有未完成的图片。' }
Write-Output '配置异常正确返回 1，没有留下临时图片。'
