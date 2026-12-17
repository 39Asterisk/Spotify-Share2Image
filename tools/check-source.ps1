#Requires -Version 7.0
# 只检查项目自写的 Kotlin、PowerShell 和 Inno Setup 源码。注释的内容是否准确仍需人工审阅。
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$issues = [Collections.Generic.List[string]]::new()
$chinese = '[\u4e00-\u9fff]'
$kotlin = 0
$powershellCount = 0
$inno = 0

# 按项目的排版识别一行内的标注和修饰符。fun interface 声明类型，接口内部的方法另行检查。
$annotations = '^(?:@[\w.:]+(?:\([^()]*\))?(?=\s|$)\s*)+'
$modifiers = 'internal|private|override|protected|suspend|inline|public|open|operator|infix|tailrec|abstract|final|external|actual|expect'
$declaration = "^(?:(?:$modifiers)\s+)*fun\s+(?!interface\b)(?=[^\s(])"
foreach ($module in 'core', 'windows', 'android') {
    $folder = Join-Path $root "$module/src"
    foreach ($file in Get-ChildItem -LiteralPath $folder -Recurse -File -Filter '*.kt') {
        $path = [IO.Path]::GetRelativePath($root, $file.FullName)
        $lines = [IO.File]::ReadAllLines($file.FullName)
        $inBlock = $isKDoc = $described = $false
        for ($n = 0; $n -lt $lines.Count; $n++) {
            $line = $lines[$n].Trim()
            # 只认可刚读到的 /** ... */ 内的中文。普通块注释会清空之前的说明。
            if (-not $inBlock -and $line.StartsWith('/*')) {
                $inBlock = $true
                $isKDoc = $line.StartsWith('/**')
                $described = $false
            }
            if ($inBlock) {
                $parts = $line -split '\*/', 2
                if ($isKDoc -and $parts[0] -match $chinese) { $described = $true }
                if ($parts.Count -eq 1) { continue }
                $inBlock = $false
                $line = $parts[1].TrimStart()
            }
            $position = "$path 第 $($n + 1) 行"
            if ($module -eq 'android' -and $line -match 'androidx\.compose\.material\.|\bfontSize\s*=|\bColor\s*\(\s*0x') {
                $issues.Add("$position 请使用 Material 3 组件和主题字阶、颜色。")
            }
            # 单独一行的 @Composable 等待后续声明，@Test fun 则在本行完成检查。
            $line = $line -creplace $annotations, ''
            if (-not $line) { continue }
            if ($line -cmatch $declaration) {
                $kotlin++
                if (-not $described) { $issues.Add("$position 缺少中文 KDoc 函数说明。") }
            }
            # 任意声明都会消耗附在它前面的说明，不能借给下一个函数。
            $described = $false
        }
    }
}

# 脚本允许连续多行说明。只向上查找紧邻声明的同类行注释，遇到空行或代码立即停止。
function Test-ShareImageLineComment([string[]] $lines, [int] $number, [string] $prefix) {
    for ($i = $number - 2; $i -ge 0; $i--) {
        if (-not $lines[$i].TrimStart().StartsWith($prefix)) { break }
        if ($lines[$i] -match $chinese) { return $true }
    }
    return $false
}

# 用 PowerShell 自带解析器区分实际函数与字符串中的示例代码，不执行被检查的脚本。
foreach ($folder in 'tools', 'installer', 'windows') {
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $root $folder) -File -Recurse -Include '*.ps1', '*.iss') {
        $path = [IO.Path]::GetRelativePath($root, $file.FullName)
        $lines = [IO.File]::ReadAllLines($file.FullName)
        if ($file.Extension -eq '.ps1') {
            $prefix = '#'
            $errors = $null
            $tree = [Management.Automation.Language.Parser]::ParseFile($file.FullName, [ref]$null, [ref]$errors)
            foreach ($problem in $errors) { $issues.Add("$path 第 $($problem.Extent.StartLineNumber) 行 $($problem.Message)") }
            $functions = $tree.FindAll({ $args[0] -is [Management.Automation.Language.FunctionDefinitionAst] }, $true)
            $numbers = $functions | ForEach-Object { $_.Extent.StartLineNumber }
            $powershellCount += $functions.Count
        } else {
            $prefix = '//'
            $numbers = for ($n = 0; $n -lt $lines.Count; $n++) {
                if ($lines[$n] -match '^\s*(function|procedure)\s+') {
                    $inno++
                    $n + 1
                }
            }
        }
        foreach ($number in $numbers) {
            if (-not (Test-ShareImageLineComment $lines $number $prefix)) {
                $issues.Add("$path 第 $number 行 缺少相邻的 $prefix 中文说明。")
            }
        }
    }
}
if ($kotlin -eq 0) { throw '未找到 Kotlin 函数，请检查源码目录。' }
if ($issues.Count) { throw ($issues -join [Environment]::NewLine) }
Write-Output "中文说明检查通过。Kotlin 具名函数 $kotlin 个，PowerShell 函数 $powershellCount 个，Inno Setup 函数及过程 $inno 个。"
Write-Output 'Android 未匹配到旧版 Material 导入、手写字号或硬编码十六进制颜色。'
