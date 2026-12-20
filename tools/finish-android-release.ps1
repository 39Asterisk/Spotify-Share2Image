#Requires -Version 7.0
# 在标签对应的源码目录运行。输入草稿附件目录和本地已签名的 APK，不读取密钥或上传文件。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Directory,
    [Parameter(Mandatory)] [string] $Apk,
    [string] $SdkPath = $env:ANDROID_HOME,
    [string] $CertificateSha256 = $env:ANDROID_CERT_SHA256
)
$ErrorActionPreference = 'Stop'
if ($CertificateSha256 -notmatch '\A[0-9a-fA-F]{64}\z') {
    throw '请通过 -CertificateSha256 或 ANDROID_CERT_SHA256 提供正式证书的 64 位十六进制 SHA-256 指纹。'
}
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

# 对临时副本验签，确保最终交付的正是通过检查的文件。
$name = "${prefix}_Android-Universal.apk"
$target = Join-Path $Directory $name
$temp = Join-Path $Directory ([guid]::NewGuid().ToString('N') + '.apk')
try {
    [IO.File]::Copy($Apk, $temp)
    & "$PSScriptRoot/verify-android-release.ps1" -Apk $temp -Version $release -VersionCode $code `
        -CertificateSha256 $CertificateSha256 -SdkPath $SdkPath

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
