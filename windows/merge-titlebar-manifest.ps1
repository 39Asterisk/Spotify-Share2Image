#Requires -Version 7.0
# 在 jpackage 完成后、生成安装文件清单和签名前，仅更新图形启动器的内嵌清单。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Exe,
    [Parameter(Mandatory)] [string] $FrameworkManifest
)
$ErrorActionPreference = 'Stop'
if (-not ('Share2Image.Build.ManifestTool' -as [type])) {
    Add-Type -Path (Join-Path $PSScriptRoot 'ManifestTool.cs')
}
$launcher = (Get-Item -LiteralPath $Exe).FullName
$framework = (Get-Item -LiteralPath $FrameworkManifest).FullName
[Share2Image.Build.ManifestTool]::Merge($launcher, $framework)
