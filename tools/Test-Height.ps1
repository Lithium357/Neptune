# Historical Minecraft 1.21.10 probe. The current 1.21.11 codec is tested by runClientGameTest / DimensionHeightChecks.
param(
    [Parameter(Mandatory=$true)][string]$JavaHome,
    [Parameter(Mandatory=$true)][string]$CachePath
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
New-Item -ItemType Directory -Path $CachePath -Force | Out-Null
$CachePath = (Resolve-Path $CachePath).Path
$manifest = Invoke-RestMethod 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
$entry = $manifest.versions | Where-Object id -eq '1.21.10'
if (-not $entry) { throw 'Minecraft 1.21.10 missing from official manifest' }
$version = Invoke-RestMethod $entry.url
$jar = Join-Path $CachePath 'server.jar'
if (-not (Test-Path $jar) -or (Get-FileHash $jar -Algorithm SHA1).Hash -ne $version.downloads.server.sha1) {
    Invoke-WebRequest $version.downloads.server.url -OutFile $jar
}
if ((Get-FileHash $jar -Algorithm SHA1).Hash -ne $version.downloads.server.sha1) { throw 'Minecraft server checksum mismatch' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($jar)
try {
    $inner = $zip.GetEntry('META-INF/versions/1.21.10/server-1.21.10.jar')
    [IO.Compression.ZipFileExtensions]::ExtractToFile($inner,(Join-Path $CachePath 'server-inner.jar'),$true)
    New-Item -ItemType Directory -Path (Join-Path $CachePath 'libraries') -Force | Out-Null
    foreach ($item in $zip.Entries) {
        if ($item.FullName.StartsWith('META-INF/libraries/') -and $item.Name.EndsWith('.jar')) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($item,(Join-Path $CachePath ('libraries/'+$item.Name)),$true)
        }
    }
} finally { $zip.Dispose() }
$classpath = "$(Join-Path $CachePath 'server-inner.jar');$(Join-Path $CachePath 'libraries/*')"
$classes = Join-Path $CachePath 'classes'
New-Item -ItemType Directory -Path $classes -Force | Out-Null
& (Join-Path $JavaHome 'bin/javac.exe') --release 21 -proc:none -cp $classpath -d $classes (Join-Path $PSScriptRoot 'HeightProbe.java')
if ($LASTEXITCODE -ne 0) { throw 'Height probe compilation failed' }
& (Join-Path $JavaHome 'bin/java.exe') -cp "$classes;$classpath" neptune.verification.HeightProbe (Join-Path $project 'evidence/vanilla-overworld.json') ac a 2>&1 |
    Tee-Object (Join-Path $project 'evidence/height-probe.txt')
if ($LASTEXITCODE -ne 0) { throw 'Height probe failed' }
