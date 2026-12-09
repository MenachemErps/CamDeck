[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$UpstreamRoot,
    [Parameter(Mandatory = $true)][string]$SidecarPublish,
    [Parameter(Mandatory = $true)][string]$Output
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path $UpstreamRoot).Path
$sidecar = (Resolve-Path $SidecarPublish).Path

$exe = Get-ChildItem $root -Filter 'CUERipper.exe' -File -Recurse |
    Where-Object { $_.FullName -match '[\\/]bin[\\/]' -and $_.FullName -match '[\\/]Release[\\/]' } |
    Sort-Object LastWriteTimeUtc -Descending |
    Select-Object -First 1
if (-not $exe) { throw 'No Release CUERipper.exe was found.' }

if (Test-Path $Output) { Remove-Item $Output -Recurse -Force }
New-Item -ItemType Directory -Path $Output -Force | Out-Null
Copy-Item (Join-Path $exe.Directory.FullName '*') $Output -Recurse -Force
Copy-Item (Join-Path $sidecar '*') $Output -Recurse -Force
Copy-Item '.\README.md' (Join-Path $Output 'README-AI.md') -Force
Copy-Item '.\LICENSE' (Join-Path $Output 'LICENSE-AI.txt') -Force
Copy-Item '.\THIRD_PARTY_NOTICES.md' (Join-Path $Output 'THIRD_PARTY_NOTICES-AI.md') -Force

$manifest = [ordered]@{
    package = 'CUERipper AI Windows x64'
    upstreamRepository = 'https://github.com/gchudov/cuetools.net'
    upstreamCommit = 'f2ec33486c233827c39d782111bbcb657f24a7e9'
    sidecarFramework = 'net8.0-windows'
    generatedUtc = [DateTimeOffset]::UtcNow.ToString('O')
}
$manifest | ConvertTo-Json | Set-Content (Join-Path $Output 'build-manifest.json') -Encoding UTF8

if (-not (Test-Path (Join-Path $Output 'CUERipper.exe'))) { throw 'Package does not contain CUERipper.exe.' }
if (-not (Test-Path (Join-Path $Output 'CUERipper.AI.exe'))) { throw 'Package does not contain CUERipper.AI.exe.' }
Write-Host "Runnable package assembled at $Output"
