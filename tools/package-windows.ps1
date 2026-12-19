#Requires -Version 7.0
<#
.SYNOPSIS
    从同一份自包含 Windows 应用清单生成中文安装包和免安装 ZIP。
.DESCRIPTION
    下载的工具仅在此项目中使用。每次先检查校验值，再从校验通过的压缩包提取编译器。
    首次打包需要联网。后续传入 -Offline 可以避免访问网络。
#>
[CmdletBinding()]
param([switch] $Offline)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$cache = Join-Path $root '.tools/installer'
$app = Join-Path $root 'dist/windows/Share2Image'
. (Join-Path $root 'installer/ImageFiles.ps1')

# 先检查清单与哈希，缺文件或内容变化时不下载工具、不生成安装包。
$entries = Get-ShareImageInstallerEntries $app (Join-Path $root '.build/windows/installer-files.json')
[void](New-Item -Path $cache -ItemType Directory -Force)

# 若本地文件未通过校验就停止。这样能在网络中断或文件内容变化时避免运行错误的编译器。
function Get-VerifiedBuildFile([string] $name, [string] $url, [string] $sha256) {
    $destination = Join-Path $cache $name
    if (-not (Test-Path -LiteralPath $destination -PathType Leaf)) {
        if ($Offline) { throw "离线模式缺少 $name，请先联网运行一次。" }
        $partial = "$destination.download"
        Invoke-WebRequest -Uri $url -OutFile $partial -MaximumRetryCount 2
        if ((Get-FileHash -LiteralPath $partial).Hash -ne $sha256) {
            throw "下载的 $name 校验失败，未使用此文件。"
        }
        Move-Item -LiteralPath $partial -Destination $destination
    }
    if ((Get-FileHash -LiteralPath $destination).Hash -ne $sha256) {
        throw "本地 $name 与项目锁定的版本不符，请检查 $destination。"
    }
    return $destination
}

# 固定版本和内容，即使翻译仓库的默认分支变更，也不会静默使用未经检查的新版。
$package = Get-VerifiedBuildFile 'tools.innosetup.6.7.3.nupkg' 'https://api.nuget.org/v3-flatcontainer/tools.innosetup/6.7.3/tools.innosetup.6.7.3.nupkg' 'F780898E402FF80612CC8D9FCB8C6E02932BD1CB4C900FFDAA31F9341CFB49F4'
[void](Get-VerifiedBuildFile 'ChineseSimplified.isl' 'https://raw.githubusercontent.com/kira-96/Inno-Setup-Chinese-Simplified-Translation/master/ChineseSimplified.isl' 'BF0751FA176569C6FAA2F6E17ED2734617BEF325D5CC06EAE030FDD0258EE778')
tar.exe -xf $package -C $cache tools
if ($LASTEXITCODE -ne 0) { throw '无法解压 Inno Setup。' }

# 开始编译。只有退出码为零且安装包存在时才输出校验值，避免上一次的旧文件被当成新包。
$compiler = Join-Path $cache 'tools/ISCC.exe'
$include = Join-Path $root ('.build/windows/' + [guid]::NewGuid().ToString('N') + '.iss')
try {
    $entries | Set-Content -LiteralPath $include -Encoding utf8BOM
    & $compiler /Qp "/DImageFiles=$include" (Join-Path $root 'installer/Share2Image.iss')
    if ($LASTEXITCODE -ne 0) { throw '安装包编译失败，请检查上面的第一条错误。' }
} finally {
    if (Test-Path -LiteralPath $include) { Remove-Item -LiteralPath $include }
}
$portable = Join-Path $root 'dist/Share2Image-Windows-x64-Portable.zip'
New-ShareImagePortable $app (Join-Path $root '.build/windows/installer-files.json') $root $portable
Get-FileHash -LiteralPath (Join-Path $root 'dist/Share2Image-Setup.exe'), $portable
