#Requires -Version 7.0
# 编译正式窗口的 JNI 库。自包含运行时与应用清单在 jpackage 完成后一起部署。
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Jdk,
    [Parameter(Mandatory)] [string] $OutputDirectory,
    [string] $Cxx = $env:CXX
)
$ErrorActionPreference = 'Stop'
if (-not $Cxx) {
    $Cxx = (Get-Command g++.exe -ErrorAction SilentlyContinue).Source
    if (-not $Cxx) {
        $Cxx = @("$env:ProgramFiles\MSYS2\ucrt64\bin\g++.exe", 'C:\msys64\ucrt64\bin\g++.exe') |
            Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    }
}
if (-not $Cxx) { throw '请安装 MSYS2 UCRT64 的 g++，或设置 CXX 指向 x64 MinGW-w64 g++.exe。' }
$compiler = (Get-Command $Cxx -CommandType Application -ErrorAction Stop).Source
[void][IO.Directory]::CreateDirectory($OutputDirectory)

# 仅在编译进程中设置工具链搜索路径，用户机器无需安装 GCC 运行库。
$previousPath = $env:PATH
try {
    $env:PATH = "$(Split-Path -Parent $compiler);$previousPath"
    & $compiler -std=c++17 -O2 -s -shared -static -fno-rtti -fno-exceptions '-Wl,--no-insert-timestamp' `
        "-I$Jdk\include" "-I$Jdk\include\win32" "$PSScriptRoot\src\main\cpp\TitleBar.cpp" `
        -o "$OutputDirectory\TitleBridge.dll" -lruntimeobject -lole32 -lcomctl32 -luser32
    if ($LASTEXITCODE -ne 0) { throw '编译 Windows 原生标题栏失败。' }
} finally {
    $env:PATH = $previousPath
}
