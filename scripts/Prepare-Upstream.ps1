[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$UpstreamRoot
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path $UpstreamRoot).Path

function Apply-PatchIfNeeded {
    param([Parameter(Mandatory = $true)][string]$Module,
          [Parameter(Mandatory = $true)][string]$Patch)

    $patchPath = Join-Path $root $Patch
    $modulePath = Join-Path $root $Module
    if (-not (Test-Path $patchPath)) {
        Write-Host "Patch not present in pinned upstream tree: $Patch"
        return
    }
    if (-not (Test-Path $modulePath)) {
        throw "Patch target is missing: $Module"
    }

    & git -C $root apply --check --directory=$Module $patchPath 2>$null
    if ($LASTEXITCODE -eq 0) {
        & git -C $root apply --directory=$Module $patchPath --whitespace=nowarn
        if ($LASTEXITCODE -ne 0) { throw "Failed to apply $Patch" }
        Write-Host "Applied $Patch"
        return
    }

    & git -C $root apply --reverse --check --directory=$Module $patchPath 2>$null
    if ($LASTEXITCODE -eq 0) {
        Write-Host "Already applied: $Patch"
        return
    }

    throw "Patch does not apply cleanly to pinned upstream: $Patch"
}

$macArchive = Join-Path $root 'ThirdParty\MAC_SDK\MAC_1086_SDK.zip'
$macFolder = Join-Path $root 'ThirdParty\MAC_SDK\Source'
if ((Test-Path $macArchive) -and -not (Test-Path $macFolder)) {
    Expand-Archive -Path $macArchive -DestinationPath (Split-Path $macArchive -Parent) -Force
}

$patches = @(
    @{ Module = 'ThirdParty/flac';            Patch = 'ThirdParty/submodule_flac_CUETools.patch' },
    @{ Module = 'ThirdParty/MAC_SDK';         Patch = 'ThirdParty/submodule_MAC_SDK_CUETools.patch' },
    @{ Module = 'ThirdParty/MAC_SDK';         Patch = 'ThirdParty/ThirdParty_MAC_SDK_CUETools.patch' },
    @{ Module = 'ThirdParty/taglib-sharp';    Patch = 'ThirdParty/submodule_taglib-sharp_CUETools.patch' },
    @{ Module = 'ThirdParty/WavPack';         Patch = 'ThirdParty/submodule_WavPack_CUETools.patch' },
    @{ Module = 'ThirdParty/WindowsMediaLib'; Patch = 'ThirdParty/submodule_WindowsMediaLib_CUETools.patch' }
)

foreach ($entry in $patches) {
    Apply-PatchIfNeeded -Module $entry.Module -Patch $entry.Patch
}

Write-Host 'Pinned upstream source is prepared.'
