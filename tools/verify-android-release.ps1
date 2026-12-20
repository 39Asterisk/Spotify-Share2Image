#Requires -Version 7.0
# 只用 Android SDK 和公开证书指纹检查 APK。签名前后使用同一套发布条件。
[CmdletBinding(DefaultParameterSetName = 'Signed')]
param(
    [Parameter(Mandatory)] [string] $Apk,
    [Parameter(Mandatory)] [string] $Version,
    [Parameter(Mandatory)] [ValidateRange(1, 2147483647)] [int] $VersionCode,
    [Parameter(Mandatory, ParameterSetName = 'Signed')]
    [ValidatePattern('\A[0-9a-fA-F]{64}\z')] [string] $CertificateSha256,
    [Parameter(Mandatory, ParameterSetName = 'Unsigned')] [switch] $Unsigned,
    [string] $SdkPath = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
# 未签名输入会让 apksigner 返回 1。逐次检查退出码，避免受调用者的原生命令设置影响。
$PSNativeCommandUseErrorActionPreference = $false
if (!$SdkPath) { throw '请设置 ANDROID_HOME 或指定 -SdkPath。' }
if ($Version -cnotmatch '\Av[0-9]+\.[0-9]+\.[0-9]+-(Release|beta\.[1-9][0-9]*)\z') {
    throw '发布名称应为 vX.Y.Z-Release 或 vX.Y.Z-beta.N。'
}
$Apk = (Get-Item -LiteralPath $Apk).FullName
$tools = Join-Path $SdkPath 'build-tools/36.0.0'
$apksigner = $IsWindows ? "$tools/apksigner.bat" : "$tools/apksigner"
$exe = $IsWindows ? '.exe' : ''

# 只接受本项目未签名构建对应的诊断，不能把签名损坏、工具异常等失败视为未签名。
$report = @(& $apksigner verify --verbose --print-certs $Apk 2>&1)
if ($Unsigned) {
    if ($LASTEXITCODE -ne 1 -or ($report -join "`n") -cne "DOES NOT VERIFY`nERROR: Missing META-INF/MANIFEST.MF") {
        throw '待签名 APK 已有签名，或无法确认它是未签名构建。'
    }
} else {
    $certs = @($report -cmatch '^Signer #\d+ certificate SHA-256 digest:')
    $subjects = @($report -cmatch '^Signer #\d+ certificate DN:')
    if ($LASTEXITCODE -ne 0 -or $report -cnotcontains 'Number of signers: 1' -or $certs.Count -ne 1 -or
        $subjects.Count -ne 1 -or $certs[0] -ne "Signer #1 certificate SHA-256 digest: $CertificateSha256") {
        throw 'APK 验签失败或签名证书与预期不符。'
    }
    # 即使发布配置误填了旧证书指纹，也不允许继续使用历史调试密钥。
    if ($CertificateSha256 -eq 'c86d88f2ee29d973a87c499a5d1d03b84fc2026ded31fea6105e34bcdef6a067' -or
        $subjects[0] -match '\bCN\s*=\s*"?Android\s+Debug"?\s*(?:[,;+]|$)') {
        throw '禁止使用 Android 调试证书签署发布包。'
    }
}

$badging = @(& "$tools/aapt2$exe" dump badging $Apk)
$expected = "package: name='app.share2image.android' versionCode='$VersionCode' versionName='$($Version.Substring(1))'"
if ($LASTEXITCODE -ne 0 -or !$badging.Count -or !$badging[0].StartsWith($expected, [StringComparison]::Ordinal) -or
    ($badging -cmatch '^application-debuggable') -or
    $badging -cnotcontains "native-code: 'arm64-v8a' 'armeabi-v7a' 'x86' 'x86_64'") {
    throw "APK 的包名、版本、调试标志或架构与 $Version 通用发布包不符。"
}
& "$tools/zipalign$exe" -c -P 16 4 $Apk
if ($LASTEXITCODE -ne 0) { throw 'APK 对齐检查失败。' }
