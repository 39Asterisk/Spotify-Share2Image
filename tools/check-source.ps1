#Requires -Version 7.0
# 检查项目自写的 Kotlin 文件。只扫描源目录，排除自动生成文件和第三方依赖。
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$issues = [Collections.Generic.List[string]]::new()
$total = 0

# 将注释、标注和函数视为同一个声明，允许注释与函数之间出现 @Composable、@Test 等标注。
# 此处是适配项目排版方式的轻量检查。它不能代替代码评审，也不判断注释内容是否准确。
function Test-ChineseDescription([string[]] $lines, [int] $functionLine) {
    $i = $functionLine - 1
    while ($i -ge 0 -and ($lines[$i] -match '^\s*@' -or -not $lines[$i].Trim())) { $i-- }
    if ($i -lt 0 -or $lines[$i] -notmatch '\*/\s*$') { return $false }
    $end = $i
    while ($i -gt 0 -and $lines[$i] -notmatch '/\*\*') { $i-- }
    return $lines[$i] -match '/\*\*' -and ($lines[$i..$end] -join ' ') -match '[\u4e00-\u9fff]'
}

# 逐行报告位置，方便新人直接从错误信息跳转到需要加注释或调整主题的地方。
$declaration = '^\s*(?:(?:internal|private|override|protected|suspend|inline|public|open|operator|infix|tailrec|abstract|final)\s+)*fun\s+'
foreach ($module in 'core', 'windows', 'android') {
    $folder = Join-Path $root "$module/src"
    foreach ($file in Get-ChildItem -LiteralPath $folder -Recurse -File -Filter '*.kt') {
        $lines = Get-Content -LiteralPath $file.FullName -Encoding utf8
        for ($n = 0; $n -lt $lines.Count; $n++) {
            $line = $lines[$n]
            $position = "$module/$($file.Name) 第 $($n + 1) 行"
            if ($line -match $declaration) {
                $total++
                if (-not (Test-ChineseDescription $lines $n)) { $issues.Add("$position 缺少中文函数说明。") }
            }
            if ($module -eq 'android' -and $line -match 'androidx\.compose\.material\.|\bfontSize\s*=|\bColor\s*\(\s*0x') {
                $issues.Add("$position 请使用 Material 3 组件和主题字阶、颜色。")
            }
        }
    }
}
if ($total -eq 0) { throw '未找到 Kotlin 源文件，请检查源码目录。' }
if ($issues.Count) { throw ($issues -join [Environment]::NewLine) }
Write-Output "检查通过。共 $total 个具名函数带有中文说明。Android 未匹配到旧版 Material 导入、手写字号或硬编码十六进制颜色。"
