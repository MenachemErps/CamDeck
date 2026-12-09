[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$required = @(
    '.github\workflows\build.yml',
    'CUERipper-AI.sln',
    'UPSTREAM.lock.json',
    'src\CUERipper.AI\CUERipper.AI.csproj',
    'tests\CUERipper.AI.Tests\CUERipper.AI.Tests.csproj',
    'integration\CUERipper.AI.LegacyBridge.csproj',
    'scripts\Prepare-Upstream.ps1',
    'scripts\Build-Upstream.ps1',
    'scripts\Collect-Release.ps1'
)
foreach ($path in $required) {
    $full = Join-Path $root $path
    if (-not (Test-Path $full)) { throw "Required repository file is missing: $path" }
}

$lock = Get-Content (Join-Path $root 'UPSTREAM.lock.json') -Raw | ConvertFrom-Json
if ($lock.commit -notmatch '^[0-9a-f]{40}$') { throw 'UPSTREAM.lock.json must contain a 40-character commit SHA.' }
$workflow = Get-Content (Join-Path $root '.github\workflows\build.yml') -Raw
if ($workflow -notmatch [regex]::Escape($lock.commit)) { throw 'The workflow upstream revision does not match UPSTREAM.lock.json.' }

python (Join-Path $root 'scripts\static_checks.py')
if ($LASTEXITCODE -ne 0) { throw 'Static repository checks failed.' }
Write-Host 'Repository verification passed.'
