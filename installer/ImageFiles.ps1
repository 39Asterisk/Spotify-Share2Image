# 只记录 jpackage 刚生成的文件。清单单独保存在 .build 中，不随免安装版分发。
function Save-ShareImageManifest([string] $image, [string] $manifest) {
    $files = [ordered]@{}
    foreach ($file in Get-ChildItem -LiteralPath $image -Force -Recurse -File | Sort-Object FullName) {
        $relative = [IO.Path]::GetRelativePath($image, $file.FullName)
        $files[$relative] = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
    }
    $files | ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding utf8
}

# 两种分发方式共用经过路径与哈希验证的清单，不扫描用户使用过的目录。
function Get-ShareImageValidatedFiles([string] $image, [string] $manifest) {
    if (-not (Test-Path -LiteralPath $manifest -PathType Leaf)) {
        throw '缺少安装文件清单，请先运行 windows/build.ps1。'
    }
    $files = Get-Content -LiteralPath $manifest -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable
    if ($files.Keys -match '(^|\\)Microsoft\.WindowsAppRuntime\.Bootstrap\.dll$') {
        throw '清单混入了旧版系统运行时引导库，请重新编译 Windows 客户端。'
    }
    foreach ($required in 'Share2Image.exe', 'ssti.exe', 'app\Share2Image.jar', 'app\Share2Image.cfg',
            'app\ssti.cfg', 'app\TitleBridge.dll', 'Microsoft.WindowsAppRuntime.dll', 'Microsoft.Internal.FrameworkUdk.dll',
            'Microsoft.UI.Windowing.dll', 'Microsoft.UI.Input.dll', 'Microsoft.UI.Windowing.Core.dll', 'CoreMessagingXP.dll',
            'Microsoft.UI.pri', 'Microsoft.WindowsAppRuntime.pri', 'Microsoft.UI.Xaml.Controls.pri',
            'app\WindowsAppSDK-License.txt', 'app\WindowsAppSDK-NOTICE.txt', 'runtime\bin\server\jvm.dll', 'runtime\lib\modules') {
        if (-not $files.Contains($required)) { throw "安装清单缺少 $required，请重新编译 Windows 客户端。" }
    }

    $base = Get-Item -LiteralPath $image -Force
    if ($base.LinkType) { throw '免安装目录不能是链接。' }
    foreach ($relative in $files.Keys) {
        # 只允许普通相对路径。逐级检查目录链接，避免路径越界、通配符和安装器指令混入清单。
        $item = $base
        foreach ($name in $relative.Split('\')) {
            if ($name -notmatch '^[\w.+ -]+$' -or $name.EndsWith('.') -or $name.EndsWith(' ')) {
                throw "安装清单中的路径无效：$relative"
            }
            $item = Get-Item -LiteralPath (Join-Path $item.FullName $name) -Force -ErrorAction Stop
            if ($item.LinkType) { throw "安装文件路径不能包含链接：$relative" }
        }
        if ($item.PSIsContainer -or (Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash -ne $files[$relative]) {
            throw "构建产物已改变，请重新编译 Windows 客户端：$relative"
        }
    }
    return $files
}

# 逐项生成 Inno Setup 的 [Files] 条目。
function Get-ShareImageInstallerEntries([string] $image, [string] $manifest) {
    $files = Get-ShareImageValidatedFiles $image $manifest
    foreach ($relative in $files.Keys) {
        $folder = [IO.Path]::GetDirectoryName($relative)
        $destination = if ($folder) { "{app}\$folder" } else { '{app}' }
        'Source: "..\dist\windows\Share2Image\{0}"; DestDir: "{1}"; Flags: ignoreversion' -f $relative, $destination
    }
}

# 便携包使用同一份应用清单以及项目许可，保留框架原始子目录和隐藏的 jpackage 元数据。
function New-ShareImagePortable([string] $image, [string] $manifest, [string] $root, [string] $output) {
    $files = Get-ShareImageValidatedFiles $image $manifest
    $temp = Join-Path ([IO.Path]::GetDirectoryName($output)) ("portable-" + [guid]::NewGuid().ToString('N') + '.tmp')
    try {
        $archive = [IO.Compression.ZipFile]::Open($temp, 'Create')
        try {
            foreach ($relative in $files.Keys) {
                $name = 'Share2Image/' + $relative.Replace('\', '/')
                [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, (Join-Path $image $relative), $name)
            }
            $notices = @(Get-Item -LiteralPath "$root/LICENSE") + @(Get-ChildItem -LiteralPath "$root/licenses" -File)
            foreach ($file in $notices) {
                $name = 'Share2Image/' + [IO.Path]::GetRelativePath($root, $file.FullName).Replace('\', '/')
                [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $name)
            }
        } finally {
            $archive.Dispose()
        }
        [IO.File]::Move($temp, $output, $true)
    } finally {
        if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp }
    }
}
