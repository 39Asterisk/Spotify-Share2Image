# 独立验证共享核心。加 -IncludeAndroid 也能在 JVM 上测试编辑器恢复规则，无需安装 Android SDK。
param(
    [string] $GradleHome = $env:GRADLE_HOME,
    [switch] $Online,
    [string] $ReferencePng,
    [switch] $IncludeAndroid
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

# Gradle 自带 Kotlin 编译器。在未设置 GRADLE_HOME 的机器上寻找已解压的 9.1 发行包。
if (-not $GradleHome) {
    $gradleDir = Get-ChildItem -Path "$HOME/.gradle/wrapper/dists/gradle-9.1.0-bin/*/gradle-9.1.0" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $gradleDir) { throw '找不到 Gradle 9.1.0，请传入 -GradleHome 或先使用 Gradle 包装器。' }
    $GradleHome = $gradleDir.FullName
}
$lib = Join-Path $GradleHome 'lib'
$stdlib = Get-ChildItem -Path "$lib/kotlin-stdlib-*.jar" | Select-Object -First 1
if (-not $stdlib) { throw 'Gradle 目录下缺少 Kotlin 标准库。' }
$deps = "$($stdlib.FullName);$root/core/libs/jsoup-1.21.2.jar"
$output = New-Item -ItemType Directory -Path (Join-Path $root '.build/common') -Force
$jar = Join-Path $output.FullName 'core-tests.jar'

# 编译和执行分开检查退出码，避免误跑上一次构建留下的测试包。
$sources = @("$root/core/src/main/kotlin", "$root/core/src/test/kotlin")
if ($IncludeAndroid) {
    $sources += "$root/android/src/main/kotlin/app/share2image/android/EditorRecovery.kt"
    $sources += "$root/android/src/androidTest/kotlin/app/share2image/android/EditorRecoveryChecks.kt"
}
java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 1.8 -classpath $deps -d $jar @sources
if ($LASTEXITCODE -ne 0) { throw '共享源码编译失败。' }
$arguments = @()
if ($Online) { $arguments += '--online' }
if ($ReferencePng) { $arguments += (Resolve-Path -LiteralPath $ReferencePng).Path }
java '-Djava.net.useSystemProxies=true' '-Djava.awt.headless=true' '-Dfile.encoding=UTF-8' "-Dshare2image.root=$root" -cp "$jar;$deps;$root/core/src/main/resources" app.share2image.core.CoreChecksKt @arguments
if ($LASTEXITCODE -ne 0) { throw '共享模块测试失败，请查看前面的错误原因。' }
if ($IncludeAndroid) {
    java '-Dfile.encoding=UTF-8' -cp "$jar;$deps;$root/core/src/main/resources" app.share2image.android.EditorRecoveryChecksKt
    if ($LASTEXITCODE -ne 0) { throw 'Android 重试和选色恢复测试失败。' }
}
