#Requires -Version 7.0
# 只对 jpackage 的全新临时目录执行。NuGet 和 MSIX 都作为归档读取，不向系统安装或注册任何包。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Image,
    [switch] $Offline
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $Image 'Share2Image.exe'
if (!(Test-Path -LiteralPath $exe -PathType Leaf) -or (Test-Path -LiteralPath "$Image/Microsoft.WindowsAppRuntime.dll")) {
    throw '需要一个尚未部署 Windows App Runtime 的全新应用目录。'
}
$work = Split-Path -Parent $Image
$cache = Join-Path $root '.tools/windows'
[void][IO.Directory]::CreateDirectory($cache)

# 版本 1.8.12，SHA-512 来自 NuGet 的 Microsoft.WindowsAppSDK.Runtime 1.8.260921001 目录条目。
$version = '1.8.260921001'
$hash = 'D70C932A083FE217DB0F215DB8039A8EA2BC7BDFB0B82800F4872A04106DC2935A2423A31CF22ED3890591892A7A68AE3403D2840C8389152D355F8532C74730'
$name = "microsoft.windowsappsdk.runtime.$version.nupkg"
$package = Join-Path $cache $name
if (!(Test-Path -LiteralPath $package -PathType Leaf)) {
    if ($Offline) { throw "离线模式缺少 $name，请联网构建一次。" }
    $url = "https://api.nuget.org/v3-flatcontainer/microsoft.windowsappsdk.runtime/$version/$name"
    $download = Join-Path $work "$name.download"
    Invoke-WebRequest -Uri $url -OutFile $download -MaximumRetryCount 2
    if ((Get-FileHash -LiteralPath $download -Algorithm SHA512).Hash -ne $hash) { throw "$name 下载校验失败。" }
    Move-Item -LiteralPath $download -Destination $package
}
if ((Get-FileHash -LiteralPath $package -Algorithm SHA512).Hash -ne $hash) { throw "$name 缓存校验失败。" }

$framework = Join-Path $work 'Microsoft.WindowsAppRuntime.1.8.msix'
$manifest = Join-Path $work 'AppxManifest.xml'
$zip = [IO.Compression.ZipFile]::OpenRead($package)
try {
    $entry = $zip.GetEntry('tools/MSIX/win10-x64/Microsoft.WindowsAppRuntime.1.8.msix')
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $framework)
    [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('license.txt'), "$Image/app/WindowsAppSDK-License.txt")
    [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('NOTICE.txt'), "$Image/app/WindowsAppSDK-NOTICE.txt")
} finally {
    $zip.Dispose()
}

# 与 Microsoft.WindowsAppSDK.Base 1.8.251216001 的 SelfContained.targets 保持一致。
# MSIX 根目录的合并 resources.pri 不适用于免注册部署，各组件自己的 PRI 和语言目录须保留。
$msix = [IO.Compression.ZipFile]::OpenRead($framework)
try {
    [IO.Compression.ZipFileExtensions]::ExtractToFile($msix.GetEntry('AppxManifest.xml'), $manifest)
    $identity = ([xml](Get-Content -Raw -LiteralPath $manifest -Encoding utf8)).Package.Identity
    if ($identity.Name -ne 'Microsoft.WindowsAppRuntime.1.8' -or $identity.ProcessorArchitecture -ne 'x64' -or
            $identity.Version -ne '8000.994.2142.0') { throw 'Windows App Runtime 的架构或版本与构建配置不符。' }
    $prefix = [IO.Path]::GetFullPath($Image).TrimEnd('\') + '\'
    $count = 0
    foreach ($entry in $msix.Entries) {
        if ($entry.FullName -eq 'resources.pri' -or
                $entry.Name -notmatch '(\.(dll|mui|png|winmd|xaml|xbf|pri)|^workloads.*\.json|^restartAgent\.exe|^map\.html)$') {
            continue
        }
        $path = [IO.Path]::GetFullPath((Join-Path $Image $entry.FullName))
        if (!$path.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw "无效的框架路径 $path" }
        [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $path)
        $count++
    }
    if ($count -ne 278) { throw "Windows App Runtime 文件数异常，预期 278，实际 $count。" }
} finally {
    $msix.Dispose()
}

# 仅图形入口需要免注册 WinRT。合并完成后才能生成安装文件哈希或签名。
& "$PSScriptRoot/merge-titlebar-manifest.ps1" -Exe $exe -FrameworkManifest $manifest
Write-Host "已随应用部署 Windows App Runtime 1.8.12 x64，共 $count 个文件。"
