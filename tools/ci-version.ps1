#Requires -Version 7.0
# 两端均从应用的同一处常量读取发布名称。只允许安全的文件名和匹配的 Git 标签。
$ErrorActionPreference = 'Stop'
$source = Get-Content -Raw -LiteralPath "$PSScriptRoot/../core/src/main/kotlin/app/share2image/core/ProjectInfo.kt"
if ($source -cnotmatch 'const val RELEASE_NAME = "(v[0-9]+\.[0-9]+\.[0-9]+-(?:Release|beta\.[1-9][0-9]*))"') {
    throw 'RELEASE_NAME 应为 vX.Y.Z-Release 或 vX.Y.Z-beta.N。'
}
$version = $Matches[1]
$tag = $version.ToLowerInvariant()
if (!$source.Contains("const val TAG = `"$tag`"")) { throw "ProjectInfo.TAG 应为 $tag。" }
if ($env:GITHUB_REF_TYPE -eq 'tag' -and $env:GITHUB_REF_NAME -cne $tag) {
    throw "当前提交对应 $tag，实际推送的标签为 $env:GITHUB_REF_NAME。"
}
$version
