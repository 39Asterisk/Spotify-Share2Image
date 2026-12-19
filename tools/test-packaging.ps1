#Requires -Version 7.0
# 用独立的小型应用目录离线验证打包清单。传入 -Compile 可再用已缓存的 Inno Setup 编译一次，不执行安装。
param([switch] $Compile)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $root 'installer/ImageFiles.ps1')
$qa = Join-Path $root '.build/qa'
$test = Join-Path $qa ('installer-' + [guid]::NewGuid().ToString('N'))
$image = Join-Path $test 'dist/windows/Share2Image'
$manifest = Join-Path $test '.build/windows/installer-files.json'

# 模拟 jpackage 文件及用户留下的额外文件，所有写入仅发生在本次测试的临时目录。
function Write-TestImageFile([string] $relative) {
    $file = Join-Path $image $relative
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($file))
    Set-Content -LiteralPath $file -Value $relative
}

# 验证失败发生在生成打包清单时，避免损坏的产物被送入编译器。
function Assert-ImageRejected([string] $reason) {
    try { [void](Get-ShareImageInstallerEntries $image $manifest) }
    catch { return }
    throw "未拦截异常情况：$reason"
}

try {
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($manifest))
    $nativeFiles = @('app\TitleBridge.dll', 'app\WindowsAppSDK-License.txt', 'app\WindowsAppSDK-NOTICE.txt',
        'Microsoft.WindowsAppRuntime.dll',
        'Microsoft.Internal.FrameworkUdk.dll', 'Microsoft.UI.Windowing.dll', 'Microsoft.UI.Input.dll',
        'Microsoft.UI.Windowing.Core.dll', 'CoreMessagingXP.dll', 'Microsoft.UI.pri',
        'Microsoft.WindowsAppRuntime.pri', 'Microsoft.UI.Xaml.Controls.pri')
    $expected = @('Share2Image.exe', 'ssti.exe', 'app\Share2Image.jar', 'app\Share2Image.cfg',
        'app\ssti.cfg', 'app\.jpackage.xml', 'runtime\bin\server\jvm.dll', 'runtime\lib\modules') + $nativeFiles
    foreach ($path in $expected) { Write-TestImageFile $path }
    Assert-ImageRejected '缺少构建清单'
    Save-ShareImageManifest $image $manifest
    $extras = @('0000000000000000000001.song.png', '私人 目录\笔记.txt', 'app\extra.jar', 'runtime\bin\extra.dll')
    foreach ($path in $extras) { Write-TestImageFile $path }

    $entries = Get-ShareImageInstallerEntries $image $manifest
    if ($entries.Count -ne $expected.Count) { throw '入包文件数与原始清单不符。' }
    foreach ($path in $expected) {
        $folder = [IO.Path]::GetDirectoryName($path)
        $dest = ("{app}\$folder").TrimEnd('\')
        if ($entries -notcontains ('Source: "..\dist\windows\Share2Image\{0}"; DestDir: "{1}"; Flags: ignoreversion' -f $path, $dest)) {
            throw "缺少正确的安装条目：$path"
        }
    }
    $script = Get-Content -LiteralPath "$root/installer/Share2Image.iss"
    if ($script -notcontains '#include ImageFiles' -or $script -match '^Source: .*\\dist\\') {
        throw '安装器必须使用清单，不能额外扫描成品目录。'
    }
    # 验证 ZIP 只包含与安装版相同的应用文件及许可，也要保留隐藏文件和语言目录。
    [void][IO.Directory]::CreateDirectory("$test/licenses")
    Copy-Item -LiteralPath "$root/LICENSE" -Destination "$test/LICENSE"
    Copy-Item -LiteralPath "$root/licenses/NOTICES.md" -Destination "$test/licenses/NOTICES.md"
    $zipPath = Join-Path $test 'dist/Share2Image-Windows-x64-Portable.zip'
    New-ShareImagePortable $image $manifest $test $zipPath
    $zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
    try {
        $wanted = ($expected + 'LICENSE' + 'licenses\NOTICES.md') | ForEach-Object { 'Share2Image/' + $_.Replace('\', '/') }
        if (Compare-Object $wanted $zip.Entries.FullName) { throw '便携包内容与清单不符。' }
    } finally {
        $zip.Dispose()
    }

    if ($Compile) {
        # 锁住无关文件。若编译器意外尝试打包其中任意一项，读取时就会失败。
        $handles = @()
        try {
            foreach ($path in $extras) { $handles += [IO.File]::Open((Join-Path $image $path), 'Open', 'Read', 'None') }
            foreach ($path in 'tools/package-windows.ps1', 'installer/Share2Image.iss', 'installer/ImageFiles.ps1',
                    'windows/packaging/Share2Image.ico', '.tools/installer/ChineseSimplified.isl',
                    '.tools/installer/tools.innosetup.6.7.3.nupkg') {
                [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$test/$path"))
                Copy-Item -LiteralPath "$root/$path" -Destination "$test/$path"
            }
            & "$test/tools/package-windows.ps1" -Offline
        } finally {
            foreach ($handle in $handles) { $handle.Dispose() }
        }
    }
    $valid = Get-Content -LiteralPath $manifest -Raw
    foreach ($native in $nativeFiles) {
        $incomplete = $valid | ConvertFrom-Json -AsHashtable
        $incomplete.Remove($native)
        $incomplete | ConvertTo-Json | Set-Content -LiteralPath $manifest
        Assert-ImageRejected "清单漏掉 $native"
    }
    $mixed = $valid | ConvertFrom-Json -AsHashtable
    $bootstrap = 'app\Microsoft.WindowsAppRuntime.Bootstrap.dll'
    Write-TestImageFile $bootstrap
    $mixed[$bootstrap] = (Get-FileHash -LiteralPath "$image\$bootstrap").Hash
    $mixed | ConvertTo-Json | Set-Content -LiteralPath $manifest
    Assert-ImageRejected '清单混入系统运行时引导库'
    $invalid = $valid | ConvertFrom-Json -AsHashtable
    # 在应用目录外放置哈希确实匹配的文件，确保拒绝原因是越界，而非找不到文件或哈希不符。
    Copy-Item -LiteralPath "$image/ssti.exe" -Destination "$test/dist/windows/escape.txt"
    $invalid['..\escape.txt'] = $invalid['ssti.exe']
    $invalid | ConvertTo-Json | Set-Content -LiteralPath $manifest
    Assert-ImageRejected '清单包含上级路径'
    Set-Content -LiteralPath $manifest -Value $valid
    Add-Content -LiteralPath "$image/ssti.exe" -Value '变更'
    Assert-ImageRejected '文件内容被修改'
    Write-TestImageFile 'ssti.exe'
    Remove-Item -LiteralPath "$image/app/.jpackage.xml"
    Assert-ImageRejected '构建产物缺失'
    Write-Output '打包回归通过。仅包含清单中的文件，拒绝缺失、变更及越界路径。'
} finally {
    # 清理前再次确认目标为本次在 .build/qa 中创建的普通子目录。
    $folder = Get-Item -LiteralPath $test -ErrorAction SilentlyContinue
    if ($folder -and -not $folder.LinkType -and $folder.Parent.FullName -eq [IO.Path]::GetFullPath($qa) -and
            $folder.Name -match '^installer-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $folder.FullName -Force -Recurse
    }
}
