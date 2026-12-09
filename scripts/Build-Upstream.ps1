[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$UpstreamRoot,
    [ValidateSet('Debug', 'Release')]
    [string]$Configuration = 'Release'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path $UpstreamRoot).Path
$project = Join-Path $root 'CUERipper\CUERipper.csproj'
if (-not (Test-Path $project)) { throw "CUERipper project was not found at $project" }

$msbuild = (Get-Command msbuild.exe -ErrorAction Stop).Source
Write-Host "Using MSBuild: $msbuild"

& $msbuild $project /restore /m /nr:false "/p:Configuration=$Configuration" /p:Platform=AnyCPU /p:RestoreIgnoreFailedSources=false
if ($LASTEXITCODE -ne 0) { throw "CUERipper build failed with exit code $LASTEXITCODE" }

$exe = Get-ChildItem $root -Filter 'CUERipper.exe' -File -Recurse |
    Where-Object { $_.FullName -match '[\\/]bin[\\/]' -and $_.FullName -match [regex]::Escape($Configuration) } |
    Sort-Object LastWriteTimeUtc -Descending |
    Select-Object -First 1
if (-not $exe) { throw 'MSBuild completed, but no CUERipper.exe was found in a bin/Release path.' }
Write-Host "Built CUERipper: $($exe.FullName)"
