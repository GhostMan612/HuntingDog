# Dot-source this file: . .\tools\enter_build_shell.ps1
# Session-local settings only; no global environment or SDK/user-cache changes.
$repoRoot = Split-Path -Parent $PSScriptRoot
$env:GRADLE_USER_HOME = Join-Path $repoRoot '.gradle-home'
if (Test-Path -LiteralPath $env:GRADLE_USER_HOME) {
    $gradleHomeItem = Get-Item -LiteralPath $env:GRADLE_USER_HOME -Force
    if ($gradleHomeItem.LinkType -eq 'Junction') {
        $env:GRADLE_USER_HOME = $gradleHomeItem.Target[0]
    }
}
$env:ANDROID_USER_HOME = Join-Path $repoRoot '.android-home'
$env:TEMP = Join-Path $repoRoot '.tmp'
$env:TMP = $env:TEMP
$env:ANDROID_EMULATOR_HOME = $env:ANDROID_USER_HOME
$env:ANDROID_AVD_HOME = Join-Path $env:ANDROID_USER_HOME 'avd'
New-Item -ItemType Directory -Force $env:GRADLE_USER_HOME, $env:ANDROID_USER_HOME, $env:TEMP, $env:ANDROID_AVD_HOME | Out-Null
# Applies to Gradle, Kotlin daemons and JVM-hosted native-library extraction.
$tempOption = '-Djava.io.tmpdir="' + $env:TEMP + '"'
if (-not $env:JAVA_TOOL_OPTIONS -or -not $env:JAVA_TOOL_OPTIONS.Contains($tempOption)) {
    $env:JAVA_TOOL_OPTIONS = "$env:JAVA_TOOL_OPTIONS $tempOption".Trim()
}
$kotlinOption = '-Dkotlin.daemon.runFilesPath="' + (Join-Path $env:TEMP 'kotlin-daemon') + '"'
if (-not $env:JAVA_TOOL_OPTIONS.Contains($kotlinOption)) {
    $env:JAVA_TOOL_OPTIONS = "$env:JAVA_TOOL_OPTIONS $kotlinOption"
}
