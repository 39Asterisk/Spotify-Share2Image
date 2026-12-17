# 只记录 jpackage 刚生成的文件。清单单独保存在 .build 中，不随免安装版分发。
function Save-ShareImageManifest([string] $image, [string] $manifest) {
    $files = [ordered]@{}
    foreach ($file in Get-ChildItem -LiteralPath $image -Force -Recurse -File | Sort-Object FullName) {
        $relative = [IO.Path]::GetRelativePath($image, $file.FullName)
        $files[$relative] = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
    }
    $files | ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding utf8
}

# 逐项验证构建产物并生成 Inno Setup 的 [Files] 条目。打包时不再扫描用户使用过的目录。
function Get-ShareImageInstallerEntries([string] $image, [string] $manifest) {
    if (-not (Test-Path -LiteralPath $manifest -PathType Leaf)) {
        throw '缺少安装文件清单，请先运行 windows/build.ps1。'
    }
    $files = Get-Content -LiteralPath $manifest -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable
    foreach ($required in 'Share2Image.exe', 'ssti.exe', 'app\Share2Image.jar', 'app\Share2Image.cfg',
            'app\ssti.cfg', 'runtime\bin\server\jvm.dll', 'runtime\lib\modules') {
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
        $folder = [IO.Path]::GetDirectoryName($relative)
        $destination = if ($folder) { "{app}\$folder" } else { '{app}' }
        'Source: "..\dist\windows\Share2Image\{0}"; DestDir: "{1}"; Flags: ignoreversion' -f $relative, $destination
    }
}
