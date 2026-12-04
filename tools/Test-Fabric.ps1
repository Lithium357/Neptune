param(
    [Parameter(Mandatory=$true)][string]$JavaHome,
    [Parameter(Mandatory=$true)][string]$GradleHome,
    [Parameter(Mandatory=$true)][string]$CachePath,
    [ValidateSet('build','test','computeBenchmark','runClientGameTest')][string]$Task = 'build'
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$previousJava = $env:JAVA_HOME
$previousGradle = $env:GRADLE_USER_HOME
try {
    $env:JAVA_HOME = $JavaHome
    $env:GRADLE_USER_HOME = $CachePath
    & (Join-Path $GradleHome 'bin/gradle.bat') -p $project --no-daemon --console=plain $Task 2>&1 |
        Tee-Object (Join-Path $project "evidence/neptune-$Task.txt")
    if ($LASTEXITCODE -ne 0) { throw "Neptune $Task failed" }
} finally {
    $env:JAVA_HOME = $previousJava
    $env:GRADLE_USER_HOME = $previousGradle
}
