param(
    [string]$BeforePath = (Join-Path $PSScriptRoot '..\build\e2e-pass\library-screen-before-confirm.json'),
    [string]$AfterPath = (Join-Path $PSScriptRoot '..\build\e2e-pass\library-screen-after-confirm.json'),
    [string]$OutputPath = (Join-Path $PSScriptRoot '..\build\e2e-pass\library-screen-comparison.md'),
    [string]$JsonOutputPath = ''
)

$ErrorActionPreference = 'Stop'

function Read-Report([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { throw "Benchmark report not found: $Path" }
    Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
}

function Values($Rows, [string]$Property) {
    @($Rows | ForEach-Object { [double]($_.$Property) })
}

function Median([double[]]$Values) {
    if ($null -eq $Values -or $Values.Count -eq 0) { return $null }
    $sorted = @($Values | Sort-Object)
    $middle = [int][Math]::Floor($sorted.Count / 2.0)
    if (($sorted.Count % 2) -eq 1) { return [double]$sorted[$middle] }
    ([double]$sorted[$middle - 1] + [double]$sorted[$middle]) / 2.0
}

function All-Frames($Rows) {
    @($Rows | ForEach-Object { @($_.frame_total_nanos | ForEach-Object { [double]$_ }) })
}

function Max-Frame-Per-Sample($Rows) {
    @($Rows | ForEach-Object {
        $frames = @($_.frame_total_nanos | ForEach-Object { [double]$_ })
        if ($frames.Count -eq 0) { 0.0 } else { ($frames | Measure-Object -Maximum).Maximum }
    })
}

function Summary($Report, [string]$Operation) {
    $rows = @($Report.measurements | Where-Object operation -eq $Operation | Sort-Object sample)
    $frames = @(All-Frames $rows)
    $maxPerSample = @(Max-Frame-Per-Sample $rows)
    $jank = @($frames | Where-Object { $_ -gt 16666667.0 })
    [pscustomobject]@{
        operation = $Operation
        samples = $rows.Count
        elapsed_median_ms = (Median (Values $rows 'input_to_visible_idle_nanos')) / 1e6
        main_cpu_median_ms = (Median (Values $rows 'main_thread_cpu_nanos')) / 1e6
        median_sample_max_frame_ms = (Median $maxPerSample) / 1e6
        max_frame_ms = if ($frames.Count) { ($frames | Measure-Object -Maximum).Maximum / 1e6 } else { 0.0 }
        jank_frame_count = $jank.Count
        jank_percent = if ($frames.Count) { 100.0 * $jank.Count / $frames.Count } else { 0.0 }
        frame_count = $frames.Count
        raw_elapsed_ms = @((Values $rows 'input_to_visible_idle_nanos') | ForEach-Object { $_ / 1e6 })
        raw_main_cpu_ms = @((Values $rows 'main_thread_cpu_nanos') | ForEach-Object { $_ / 1e6 })
        raw_sample_max_frame_ms = @($maxPerSample | ForEach-Object { $_ / 1e6 })
        raw_jank_frame_counts = @($rows | ForEach-Object {
            @($_.frame_total_nanos | Where-Object { [double]$_ -gt 16666667.0 }).Count
        })
    }
}

function Number($Value, [int]$Digits = 2) {
    if ($null -eq $Value) { return 'n/a' }
    $format = '{0:N' + $Digits + '}'
    [string]::Format([Globalization.CultureInfo]::InvariantCulture, $format, [double]$Value)
}

$before = Read-Report $BeforePath
$after = Read-Report $AfterPath
if ($before.profile -eq $true -or $after.profile -eq $true -or
    $before.benchmark_times_gateable -eq $false -or $after.benchmark_times_gateable -eq $false) {
    throw 'Profiling or incomplete runs cannot be used as performance gates.'
}
if ([int]$before.songs -ne [int]$after.songs) { throw "Unmatched workload song count: $($before.songs) vs $($after.songs)" }
if ([int]$before.samples_per_operation -ne [int]$after.samples_per_operation) { throw "Unmatched sample count: $($before.samples_per_operation) vs $($after.samples_per_operation)" }
if ($before.scope -ne $after.scope) { throw 'Before and after reports do not have the same benchmark scope.' }
if ([int]$before.songs -ne 5000 -or [int]$before.samples_per_operation -ne 5) {
    throw 'This comparison requires the production harness workload of 5000 songs and five samples per sort.'
}

$beforeOperations = @($before.measurements | ForEach-Object operation | Sort-Object -Unique)
$afterOperations = @($after.measurements | ForEach-Object operation | Sort-Object -Unique)
$matchedOperations = @($beforeOperations | Where-Object { $_ -in $afterOperations })
$beforeOnly = @($beforeOperations | Where-Object { $_ -notin $afterOperations })
$afterOnly = @($afterOperations | Where-Object { $_ -notin $beforeOperations })
foreach ($operation in @('sort_ARTIST','sort_DURATION','sort_DATE_ADDED','sort_A_Z','search_exact_title','scroll_12_gestures')) {
    if ($operation -notin $matchedOperations) { throw "Required operation is missing from a report: $operation" }
}
foreach ($operation in $matchedOperations) {
    $beforeSamples = @($before.measurements | Where-Object operation -eq $operation | ForEach-Object sample | Sort-Object)
    $afterSamples = @($after.measurements | Where-Object operation -eq $operation | ForEach-Object sample | Sort-Object)
    if (($beforeSamples -join ',') -ne ($afterSamples -join ',')) {
        throw ('Unmatched sample IDs for ' + $operation + ': before=' + ($beforeSamples -join ',') + ' after=' + ($afterSamples -join ','))
    }
    if ($operation.StartsWith('sort_') -and ($beforeSamples -join ',') -ne '0,1,2,3,4') {
        throw "A sort operation must contain every sample from 0 to 4: $operation"
    }
}

$matched = @($matchedOperations | ForEach-Object {
    $b = Summary $before $_
    $a = Summary $after $_
    [pscustomobject]@{
        operation = $_; before = $b; after = $a
        elapsed_delta_percent = if ($b.elapsed_median_ms) { 100.0 * ($a.elapsed_median_ms - $b.elapsed_median_ms) / $b.elapsed_median_ms } else { $null }
        main_cpu_delta_percent = if ($b.main_cpu_median_ms) { 100.0 * ($a.main_cpu_median_ms - $b.main_cpu_median_ms) / $b.main_cpu_median_ms } else { $null }
        observed_not_higher = [ordered]@{
            elapsed_median = $a.elapsed_median_ms -le $b.elapsed_median_ms
            main_cpu_median = $a.main_cpu_median_ms -le $b.main_cpu_median_ms
            max_frame = $a.max_frame_ms -le $b.max_frame_ms
            jank_frame_count = $a.jank_frame_count -le $b.jank_frame_count
            jank_percent = $a.jank_percent -le $b.jank_percent
        }
    }
})

$requiredCorrectnessFlags = @('search_hides_nonmatching_visible_songs','scroll_moves_forward_and_back',
    'scroll_starts_at_first_alphabetic_song','swipe_left_queue_and_right_next_after_filter',
    'headers_after_filter','same_id_metadata_and_remembered_swipe_refresh','sort_changes_return_to_first_song')
$flags = @('known_recycled_first_row_after_clear') + $requiredCorrectnessFlags
$beforeFlags = [ordered]@{}; $afterFlags = [ordered]@{}
foreach ($name in $flags) {
    $beforeFlags[$name] = if ($before.PSObject.Properties.Name -contains $name) { $before.$name } else { $null }
    $afterFlags[$name] = if ($after.PSObject.Properties.Name -contains $name) { $after.$name } else { $null }
}
$missingCorrectnessFlags = @($requiredCorrectnessFlags | Where-Object { $null -eq $afterFlags[$_] })
$failedCorrectnessFlags = @($requiredCorrectnessFlags | Where-Object { $null -ne $afterFlags[$_] -and $afterFlags[$_] -ne $true })
$correctnessStatus = if ($missingCorrectnessFlags.Count) { 'incomplete' } elseif ($failedCorrectnessFlags.Count) { 'fail' } else { 'pass' }
$failedMetricGates = @($matched | ForEach-Object {
    $row = $_
    foreach ($metric in @('elapsed_median','main_cpu_median','max_frame','jank_frame_count')) {
        if (-not $row.observed_not_higher[$metric]) { "$($row.operation)/$metric" }
    }
})

if (-not $JsonOutputPath) { $JsonOutputPath = [IO.Path]::ChangeExtension($OutputPath, '.json') }
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $OutputPath) | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $JsonOutputPath) | Out-Null

$json = [ordered]@{
    generated_utc = [DateTime]::UtcNow.ToString('o')
    before_path = (Resolve-Path -LiteralPath $BeforePath).Path
    after_path = (Resolve-Path -LiteralPath $AfterPath).Path
    workload = [ordered]@{ songs = [int]$before.songs; samples_per_operation = [int]$before.samples_per_operation; scope = $before.scope }
    matched_operations = $matchedOperations; before_only_operations = $beforeOnly; after_only_operations = $afterOnly
    correctness = [ordered]@{
        before = $beforeFlags; after = $afterFlags
        after_status = $correctnessStatus
        after_passed = $correctnessStatus -eq 'pass'
        missing_after_checks = $missingCorrectnessFlags
        failed_after_checks = $failedCorrectnessFlags
    }
    performance_gates = [ordered]@{
        scope = 'Each matched operation after <= before: elapsed median, main CPU median, worst frame, and total jank frame count'
        all_passed = $failedMetricGates.Count -eq 0
        failed = $failedMetricGates
    }
    summaries = @($matched | ForEach-Object {
        [ordered]@{ operation = $_.operation; before = $_.before; after = $_.after; elapsed_delta_percent = $_.elapsed_delta_percent; main_cpu_delta_percent = $_.main_cpu_delta_percent; observed_not_higher = $_.observed_not_higher }
    })
}
$json | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $JsonOutputPath -Encoding utf8

$lines = [System.Collections.Generic.List[string]]::new()
$lines.Add('# LibraryScreen before/after comparison'); $lines.Add('')
$lines.Add("Matched workload: **$($before.songs) seeded songs**, **$($before.samples_per_operation) samples per sort operation**, production LibraryScreen, debug build.")
$lines.Add("Inputs: BeforePath = $($json.before_path); AfterPath = $($json.after_path)."); $lines.Add('')
$lines.Add('| Operation | Before elapsed ms | After elapsed ms | Delta | Before CPU ms | After CPU ms | CPU delta | Before max frame ms | After max frame ms | Before jank frames / total | After jank frames / total |')
$lines.Add('| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |')
foreach ($row in $matched) {
    $b = $row.before; $a = $row.after
    $lines.Add("| $($row.operation) | $(Number $b.elapsed_median_ms) | $(Number $a.elapsed_median_ms) | $(Number $row.elapsed_delta_percent)% | $(Number $b.main_cpu_median_ms) | $(Number $a.main_cpu_median_ms) | $(Number $row.main_cpu_delta_percent)% | $(Number $b.max_frame_ms) | $(Number $a.max_frame_ms) | $($b.jank_frame_count) / $($b.frame_count) ($(Number $b.jank_percent)%) | $($a.jank_frame_count) / $($a.frame_count) ($(Number $a.jank_percent)%) |")
}
$lines.Add(''); $lines.Add('Max frame is the worst FrameMetrics.TOTAL_DURATION observed across the operation. A jank frame exceeds 16.67 ms. The table reports jank counts and the share of delivered frames. Raw per-sample elapsed, main CPU and jank counts, plus each observed after <= before metric gate, are in the JSON sidecar. The gates describe these samples only and are not statistical significance tests.')
$lines.Add("All matched elapsed/CPU/max-frame/jank-count gates passed: $($json.performance_gates.all_passed)."); $lines.Add('')
$lines.Add('## Correctness gates'); $lines.Add('')
$lines.Add("- Before known issue: known_recycled_first_row_after_clear=$($beforeFlags.known_recycled_first_row_after_clear), swipe gate $($beforeFlags.swipe_left_queue_and_right_next_after_filter).")
$lines.Add("- After: swipe/header gate $($afterFlags.swipe_left_queue_and_right_next_after_filter)/$($afterFlags.headers_after_filter), same-ID metadata and remembered swipe $($afterFlags.same_id_metadata_and_remembered_swipe_refresh).")
$lines.Add("- After exact-search exclusion: $($afterFlags.search_hides_nonmatching_visible_songs). Untimed scroll movement in both directions: $($afterFlags.scroll_moves_forward_and_back). Combined correctness status: $correctnessStatus.")
$lines.Add("- Sorting while scrolled returns to the first song: $($afterFlags.sort_changes_return_to_first_song).")
if ($missingCorrectnessFlags.Count) { $lines.Add("- Checks absent from this report: $($missingCorrectnessFlags -join ', '). An older report is incomplete evidence for the strengthened correctness gate.") }
if ($afterOnly.Count) { $lines.Add("- After-only operation(s): $($afterOnly -join ', '). Excluded from timing comparisons.") }
$lines.Add(''); $lines.Add('## Reproduction commands'); $lines.Add('')
$fence = ([string][char]96) * 3
$lines.Add($fence + 'powershell')
$lines.Add('.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --console=plain')
$lines.Add('$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"')
$lines.Add('$serial = "emulator-5580"')
$lines.Add('# The baseline APK must be built from the pre-change production tree with the SAME benchmark harness; save that APK before applying production edits.')
$lines.Add('& $adb -s $serial install -r build\e2e-pass\baseline-debug.apk')
$lines.Add('& $adb -s $serial install -r app\build\outputs\apk\androidTest\debug\lumen-debug-androidTest.apk')
$lines.Add('& $adb -s $serial shell am instrument -w -r -e class com.lumen.audio.performance.LibraryScreenBenchmarkTest -e libraryPhase before com.lumen.audio.test/androidx.test.runner.AndroidJUnitRunner')
$lines.Add('& $adb -s $serial shell run-as com.lumen.audio cat files/performance/library-screen-before.json > build\e2e-pass\library-screen-before-confirm.json')
$lines.Add('& $adb -s $serial install -r app\build\outputs\apk\debug\lumen-debug.apk')
$lines.Add('& $adb -s $serial shell am instrument -w -r -e class com.lumen.audio.performance.LibraryScreenBenchmarkTest -e libraryPhase after com.lumen.audio.test/androidx.test.runner.AndroidJUnitRunner')
$lines.Add('& $adb -s $serial shell run-as com.lumen.audio cat files/performance/library-screen-after.json > build\e2e-pass\library-screen-after-confirm.json')
$lines.Add('.\scripts\summarize-library-benchmark.ps1')
$lines.Add($fence)
$lines.Add(''); $lines.Add('## Fairness and limits'); $lines.Add('')
$lines.Add('- Both reports must retain the same seeded 5,000-song fixture, five samples per sort, accessibility input path, 120 ms pre-action settling interval, 60 ms post-frame collection interval, and frame listener. The script rejects mismatched song counts, sample counts, or scope text.')
$lines.Add('- Scope/count validation cannot prove APK or fixture provenance. Keep the baseline and tested APK hashes, the harness source revision, emulator profile, sample order, and install commands with the raw reports. Search and scroll have one measured sample each.')
$lines.Add('- These are debug emulator measurements with no audio playback or remote network. They cover production composition, filtering/sorting/grouping, lazy rows, artwork requests, and window frames. They do not establish release performance, cold launch, first network extraction, or whole-app speedup.')
$lines.Add('- Before and after initialization differ outside timing: the baseline waits for its automatic MediaStore scan before seeding, while the after build starts from the seeded source. The baseline returns before swipe and metadata assertions because it already exhibited stale recycled content; its timing success is not a correctness pass.')
$lines.Add('- FrameMetrics includes a 60 ms tail after the timed operation. The harness does not record the listener callback dropped-frame count, so jank/max refer to delivered frame samples only. Fixed-duration scroll gestures and accessibility polling contribute to elapsed time.')
$lines.Add('- Exact-search exclusion and scroll movement checks run outside timed operations. Scroll correctness uses additional forward/reverse gestures after the original timed 12 gestures and compares visible song identities, without requiring an exact final pixel coordinate. The matched timing path and fixture stay unchanged.')
$lines.Add('- Correctness gates remain separate from timing. The after report must pass search exclusion, real scroll movement, scroll reset on all sort changes, swipe-left queueing, swipe-right queue-next, section headers, and same-ID metadata refresh with the refreshed object reaching the queue.')
$lines.Add('- A timing regression is reported as a regression. The script does not turn latency into a pass condition or omit slow samples.')
$lines | Set-Content -LiteralPath $OutputPath -Encoding utf8
Write-Output "Wrote $OutputPath"; Write-Output "Wrote $JsonOutputPath"
