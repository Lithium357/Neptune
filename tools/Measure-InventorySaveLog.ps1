param(
    [Parameter(Mandatory = $true)][string] $LogPath,
    [string] $OutputPath,
    [ValidateSet('SAVE', 'REQUEST', 'CAPTURE', 'IO', 'AUTOSAVE CAPTURE', 'AUTOSAVE IO')][string] $Phase = 'SAVE'
)
$ErrorActionPreference = 'Stop'
$stages = @('capture', 'compress', 'replace', 'statistics', 'advancements', 'readback', 'hostVerify', 'other')
$reader = [IO.File]::OpenText((Resolve-Path -LiteralPath $LogPath).Path)
try {
    $samples = @(while (($line = $reader.ReadLine()) -ne $null) {
        if (-not $line.Contains("CUBE INVENTORY $Phase PROFILE:")) { continue }
        $sample = [ordered]@{}
        foreach ($match in [regex]::Matches($line, '(\w+)=(\w+)')) {
            $value = $match.Groups[2].Value
            $sample[$match.Groups[1].Value] = if ($value -eq 'true') { $true } elseif ($value -eq 'false') { $false } else { [long]$value }
        }
        if (-not $sample.Contains('totalNanos') -or $sample.totalNanos -le 0) { throw 'Missing/invalid total time' }
        if (-not $sample.verified) { throw 'A receipt did not verify; inspect the original failure before accepting these timings' }
        if ($Phase -eq 'SAVE' -and ($sample.captureCalls -ne 1 -or $sample.compressCalls -ne 1 -or $sample.replaceCalls -ne 1)) {
            throw 'Native player-file instrumentation did not cover exactly one capture/compression/replacement'
        }
        if ($Phase.EndsWith('CAPTURE') -and $sample.captureCalls -ne 1) { throw 'Native owner capture stage is missing' }
        $accounted = 0L
        foreach ($stage in $stages) {
            $key = $stage + 'Nanos'
            if (-not $sample.Contains($key) -or $sample[$key] -lt 0) { throw "Invalid/missing stage: $key" }
            $accounted += $sample[$key]
        }
        if ($accounted -ne $sample.totalNanos) { throw 'Stage timings do not partition the total' }
        [pscustomobject]$sample
    })
} finally { $reader.Dispose() }
if ($samples.Count -eq 0) { throw 'No inventory receipt profiles found' }
$measurements = [ordered]@{}
foreach ($stage in @('total') + $stages) {
    $key = $stage + 'Nanos'
    $values = @($samples | ForEach-Object { $_.$key } | Sort-Object)
    $aggregate = $values | Measure-Object -Sum -Maximum -Average
    $measurements[$stage] = [ordered]@{
        totalMillis = $aggregate.Sum / 1e6
        meanMillis = $aggregate.Average / 1e6
        p50Millis = $values[[Math]::Ceiling($values.Count * 0.50) - 1] / 1e6
        p95Millis = $values[[Math]::Ceiling($values.Count * 0.95) - 1] / 1e6
        maximumMillis = $aggregate.Maximum / 1e6
    }
}
$result = [ordered]@{
    source = [IO.Path]::GetFileName($LogPath)
    phase = $Phase
    sourceSha256 = (Get-FileHash -LiteralPath $LogPath -Algorithm SHA256).Hash.ToLowerInvariant()
    samples = $samples.Count
    pendingSamples = @($samples | Where-Object pending).Count
    measurements = $measurements
    slowestReceipt = $samples | Sort-Object totalNanos -Descending | Select-Object -First 1
    scope = 'Only the named phase. SAVE is the historical synchronous receipt. REQUEST measures native host/stat/advancement dispatch and admission; CAPTURE measures deferred owner serialization; IO measures worker file persistence including both temporary and primary validations. AUTOSAVE phases have no expected transaction-pending flag. Verified means validation for that phase, not whole-transaction completion. IO other includes compression/force/backup/replace. Zero stages can be inapplicable/uninstrumented; maxima can come from different operations. Controlled pauses must be excluded explicitly. Not TPS/FPS or power-loss certification.'
}
$json = $result | ConvertTo-Json -Depth 6
if ($OutputPath) { [IO.File]::WriteAllText($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputPath), $json + [Environment]::NewLine) }
$json
