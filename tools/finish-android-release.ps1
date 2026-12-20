#Requires -Version 7.0
# 在标签对应的源码目录运行。输入草稿附件目录和本地已签名的 APK，不读取密钥或上传文件。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Directory,
    [Parameter(Mandatory)] [string] $Apk,
    [string] $SdkPath = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
if (!$SdkPath) { throw '请设置 ANDROID_HOME 或指定 -SdkPath。' }
$tools = Join-Path $SdkPath 'build-tools/36.0.0'
$root = Split-Path -Parent $PSScriptRoot
$Directory = (Get-Item -LiteralPath $Directory).FullName
$Apk = (Get-Item -LiteralPath $Apk).FullName
$release = & "$PSScriptRoot/ci-version.ps1"
$prefix = "Spotify-Share2Image_$release"
if ((Get-Content -Raw -LiteralPath "$root/android/build.gradle") -cnotmatch '(?m)^\s*versionCode\s*=\s*(\d+)\s*$') {
    throw '未找到 Android versionCode。'
}
$code = $Matches[1]

# 只读取三个约定文件，不将下载的校验清单当成路径列表使用。
$manifest = Join-Path $Directory 'SHA256SUMS.txt'
$lines = @(Get-Content -LiteralPath $manifest)
$sums = foreach ($suffix in 'Windows-x64-Installer.exe', 'Windows-x64-Portable.zip', 'Source.zip') {
    $name = "${prefix}_$suffix"
    $hash = (Get-FileHash -LiteralPath (Join-Path $Directory $name) -Algorithm SHA256).Hash.ToLowerInvariant()
    $line = "$hash  $name"
    if ($lines -cnotcontains $line) { throw "草稿附件校验失败 $name" }
    $line
}

# 对临时副本验签，确保最终交付的正是通过检查的文件。证书指纹取自 v1.0.0-Release。
$name = "${prefix}_Android-Universal.apk"
$target = Join-Path $Directory $name
$temp = Join-Path $Directory ([guid]::NewGuid().ToString('N') + '.apk')
try {
    [IO.File]::Copy($Apk, $temp)
    $fingerprint = 'c86d88f2ee29d973a87c499a5d1d03b84fc2026ded31fea6105e34bcdef6a067'
    $certs = @(& "$tools/apksigner.bat" verify --print-certs $temp | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
    if ($LASTEXITCODE -or $certs.Count -ne 1 -or $certs[0] -ne "Signer #1 certificate SHA-256 digest: $fingerprint") {
        throw 'APK 验签失败或签名证书与已发布版本不符。'
    }
    $badging = @(& "$tools/aapt2.exe" dump badging $temp)
    $expected = "package: name='app.share2image.android' versionCode='$code' versionName='$($release.Substring(1))'"
    if ($LASTEXITCODE -or !$badging[0].StartsWith($expected) -or ($badging -match '^application-debuggable') -or
        $badging -cnotcontains "native-code: 'arm64-v8a' 'armeabi-v7a' 'x86' 'x86_64'") {
        throw "APK 的包名、版本、调试标志或架构与 $release 通用发布包不符。"
    }
    & "$tools/zipalign.exe" -c -P 16 4 $temp
    if ($LASTEXITCODE) { throw 'APK 对齐检查失败。' }

    $hash = (Get-FileHash -LiteralPath $temp -Algorithm SHA256).Hash.ToLowerInvariant()
    $apkLine = "$hash  $name"
    if ($lines.Count -ne 3 -and !($lines.Count -eq 4 -and $lines -ccontains $apkLine)) {
        throw '校验清单有额外条目或已记录其他 APK。'
    }
    if (Test-Path -LiteralPath $target) {
        if ((Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -ne $hash) { throw "拒绝覆盖不同的 APK $target" }
    } else {
        [IO.File]::Move($temp, $target)
    }
    [IO.File]::WriteAllText($temp, ((@($apkLine) + $sums) -join "`n") + "`n")
    [IO.File]::Move($temp, $manifest, $true)
    Write-Output "已核对四个附件。请将 $name 和更新后的 SHA256SUMS.txt 上传至对应的发布草稿。"
} finally {
    [IO.File]::Delete($temp)
}
