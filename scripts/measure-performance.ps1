param(
    [string]$Serial = 'emulator-5580',
    [string]$Adb = '',
    [string]$OutputDirectory = ''
)

$ErrorActionPreference = 'Stop'
$taskRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
if (-not $Adb) {
    $taskSdk = $env:ANDROID_HOME
    if (-not $taskSdk) { $taskSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $Adb = Join-Path $taskSdk 'platform-tools\adb.exe'
}
if (-not (Test-Path -LiteralPath $Adb)) { throw "adb not found: $Adb" }
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $taskRoot 'build\performance' }
$taskOldSerial = $env:ANDROID_SERIAL
$taskOldSdk = $env:ANDROID_HOME
Push-Location -LiteralPath $taskRoot
try {
    $env:ANDROID_SERIAL = $Serial
    if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = Split-Path -Parent (Split-Path -Parent $Adb) }
    & $Adb -s $Serial get-state
    if ($LASTEXITCODE -ne 0) { throw "Start an Android emulator or connect device $Serial first." }

    & .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Build or JVM regressions failed.' }
    & $Adb -s $Serial install -r (Join-Path $taskRoot 'app\build\outputs\apk\debug\lumen-debug.apk')
    if ($LASTEXITCODE -ne 0) { throw 'App installation failed.' }
    & $Adb -s $Serial install -r (Join-Path $taskRoot 'app\build\outputs\apk\androidTest\debug\lumen-debug-androidTest.apk')
    if ($LASTEXITCODE -ne 0) { throw 'Test installation failed.' }

    # Direct instrumentation leaves the three private reports installed for retrieval.
    New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
    $taskRun = & $Adb -s $Serial shell am instrument -w -r com.lumen.audio.test/androidx.test.runner.AndroidJUnitRunner
    $taskRun | Set-Content -LiteralPath (Join-Path $OutputDirectory 'instrumentation.log') -Encoding utf8
    $taskRun | Select-Object -Last 12
    if ($LASTEXITCODE -ne 0 -or ($taskRun -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed') -or
        -not ($taskRun -match 'OK \(')) { throw 'Android regressions or benchmarks failed. Inspect instrumentation.log.' }

    foreach ($taskReport in @('library-rows.json', 'search-reopen.json', 'audio-cache.json')) {
        $taskJson = & $Adb -s $Serial shell run-as com.lumen.audio cat "files/performance/$taskReport"
        if ($LASTEXITCODE -ne 0) { throw "Missing benchmark report: $taskReport" }
        $taskContent = $taskJson -join [Environment]::NewLine
        $null = $taskContent | ConvertFrom-Json
        [System.IO.File]::WriteAllText((Join-Path $OutputDirectory $taskReport), $taskContent)
    }
    Write-Output "Raw benchmark reports: $OutputDirectory"
} finally {
    $env:ANDROID_SERIAL = $taskOldSerial
    $env:ANDROID_HOME = $taskOldSdk
    Pop-Location
}
