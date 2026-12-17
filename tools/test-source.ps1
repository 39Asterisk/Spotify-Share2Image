#Requires -Version 7.0
# 用隔离的源码片段测试注释检查器。只读取测试片段，避免改写项目中的真实函数和注释。
$ErrorActionPreference = 'Stop'
$qa = Join-Path (Split-Path -Parent $PSScriptRoot) '.build/qa'
$sample = Join-Path $qa ('source-' + [guid]::NewGuid().ToString('N'))
try {
    foreach ($child in 'core/src', 'windows/src', 'android/src', 'tools', 'installer') {
        [void](New-Item -ItemType Directory -Path (Join-Path $sample $child) -Force)
    }
    $checker = Join-Path $sample 'tools/check-source.ps1'
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'check-source.ps1') -Destination $checker
    $kt = Join-Path $sample 'windows/src/Cases.kt'
    $ps = Join-Path $sample 'tools/Example.ps1'
    $iss = Join-Path $sample 'installer/Example.iss'
    # fun interface 自身不是函数。接口方法、同行标注与分行标注一共三个函数。
    @'
fun interface Loader {
    /** 读取测试数据。 */
    fun load(): String
}
/** 核对返回值。 */
@Test fun verify() {}
/** 切换页面。 */
@Composable
private fun Preview() {}
'@ | Set-Content -LiteralPath $kt
    Set-Content -LiteralPath $ps -Value @('# 模拟调用。', 'function Test-Example {}')
    Set-Content -LiteralPath $iss -Value @('// 模拟安装。', 'procedure Example();')
    $report = & $checker
    if (-not ($report -match 'Kotlin 具名函数 3 个')) { throw "函数统计错误 $report" }

    # 检查器应一次列出所有问题，前一项的说明不能被下一项借用。
    Add-Content -LiteralPath $kt -Value @('@Test fun missing() {}', '/* 普通块注释 */', 'fun noKDoc() {}')
    Set-Content -LiteralPath $ps -Value 'function Test-Example {}'
    Set-Content -LiteralPath $iss -Value 'procedure Example();'
    $failure = ''
    try { & $checker } catch { $failure = $_.Exception.Message }
    if ([regex]::Matches($failure, 'Cases\.kt 第').Count -ne 2 -or
        $failure -notmatch 'Example\.ps1 第' -or $failure -notmatch 'Example\.iss 第') {
        throw "注释漏检或误报 $failure"
    }
    Write-Output '注释检查器回归通过。覆盖同行与分行标注、接口方法、说明串用及脚本缺注释。'
} finally {
    # 仅清理本次在项目测试目录中创建的普通子目录。
    $folder = Get-Item -LiteralPath $sample -ErrorAction SilentlyContinue
    if ($folder -and -not $folder.LinkType -and $folder.Parent.FullName -eq [IO.Path]::GetFullPath($qa) -and
        $folder.Name -match '^source-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $folder.FullName -Recurse -Force
    }
}
