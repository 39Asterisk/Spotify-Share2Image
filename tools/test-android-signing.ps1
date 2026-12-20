#Requires -Version 7.4
# 在普通 CI 中使用一次性证书演练实际发布包，绝不读取发布密钥或保存测试成品。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Apk,
    [string] $SdkPath = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$version = & "$PSScriptRoot/ci-version.ps1"
if ((Get-Content -Raw -LiteralPath "$root/android/build.gradle") -cnotmatch '(?m)^\s*versionCode\s*=\s*(\d+)\s*$') {
    throw '未找到 Android versionCode。'
}
$checks = @{ Version = $version; VersionCode = $Matches[1]; SdkPath = $SdkPath }
$verify = "$PSScriptRoot/verify-android-release.ps1"
$Apk = (Get-Item -LiteralPath $Apk).FullName
& $verify @checks -Apk $Apk -Unsigned

$tools = Join-Path $SdkPath 'build-tools/36.0.0'
$signer = Join-Path $tools ($IsWindows ? 'apksigner.bat' : 'apksigner')
$dir = [IO.Directory]::CreateTempSubdirectory('share2image-test-')
$ks = Join-Path $dir.FullName 'test.jks'
$der = Join-Path $dir.FullName 'cert.der'
$signed = Join-Path $dir.FullName 'test.apk'
$previous = $env:SHARE2IMAGE_TEST_PASSWORD
try {
    $env:SHARE2IMAGE_TEST_PASSWORD = [guid]::NewGuid().ToString('N')
    $options = @('-keystore', $ks, '-storepass:env', 'SHARE2IMAGE_TEST_PASSWORD', '-alias', 'ci-test')
    & keytool -genkeypair @options -keypass:env SHARE2IMAGE_TEST_PASSWORD -storetype JKS `
        -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=Share2Image CI Test' -noprompt
    & keytool -exportcert @options -file $der
    $pin = (Get-FileHash -LiteralPath $der -Algorithm SHA256).Hash.ToLowerInvariant()
    & $signer sign --ks $ks --ks-key-alias ci-test --ks-pass env:SHARE2IMAGE_TEST_PASSWORD `
        --key-pass env:SHARE2IMAGE_TEST_PASSWORD --debuggable-apk-permitted false `
        --v4-signing-enabled false --out $signed $Apk
    & $verify @checks -Apk $signed -CertificateSha256 $pin
    # 确认一个密码正确、签名有效但身份不符的密钥仍会被拒绝。
    $rejected = $false
    try { & $verify @checks -Apk $signed -CertificateSha256 ('0' * 64) }
    catch {
        if ($_.Exception.Message -notmatch '签名证书') { throw }
        $rejected = $true
    }
    if (!$rejected) { throw '未拦截错误的签名证书。' }
    Write-Output 'Android 发布包检查、一次性签名、验签与错误指纹拦截通过。'
} finally {
    $env:SHARE2IMAGE_TEST_PASSWORD = $previous
    foreach ($file in $ks, $der, $signed) { [IO.File]::Delete($file) }
    $dir.Delete()
}
