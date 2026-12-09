# CUERipper host integration

CUERipper is a legacy .NET Framework application, while the AI/settings UI is a separate .NET 8 Windows executable. This process boundary avoids forcing the full upstream solution to migrate frameworks and keeps API-provider dependencies isolated.

1. Publish `CUERipper.AI` and copy its publish output next to `CUERipper.exe`.
2. Copy `integration/LegacyBridge.cs` into the upstream `CUERipper` project and include it in `CUERipper.csproj`.
3. Add the three host hooks below.

## 1. Ask for the cover photo before media scanning

Add a field to `frmCUERipper`:

```csharp
private AiSidecarBridge.Metadata _aiMetadata;
```

In the form's first-shown/startup path, **before the existing drive/media scan**, call:

```csharp
_aiMetadata = AiSidecarBridge.CaptureBeforeDiscInsertion(this);
```

The user can skip the dialog. Exit code 10 means “skipped” and must not prevent normal ripping.

## 2. Fill only metadata that CUERipper did not obtain

After CUERipper completes its normal metadata lookup and has created its album and track metadata objects:

```csharp
if (_aiMetadata != null)
{
    AiSidecarBridge.ApplyOnlyMissing(
        albumMetadataObject,
        trackMetadataObjects,
        _aiMetadata,
        imagePath => LoadCoverIntoCueRipper(imagePath));

    RefreshMetadataControls();
}
```

Replace only these host-specific placeholders with the names used by the pinned upstream revision:

- `albumMetadataObject`
- `trackMetadataObjects`
- `LoadCoverIntoCueRipper`
- `RefreshMetadataControls`

The bridge recognizes common CUETools metadata property names by reflection. It preserves existing CUERipper/CDDB/MusicBrainz fields and fills blanks only.

## 3. Export only after a successful rip

In CUERipper's success-completion path, after encoders and tags have closed their output files:

```csharp
await AiSidecarBridge.ExportCompletedRipAsync(completedAlbumDirectory);
```

`completedAlbumDirectory` must be the local, fully closed album output directory—not an individual track path. Do not call this hook on a failed or canceled rip. Export progress and errors are written to `%LOCALAPPDATA%\CUERipperAI\last-operation.log`.

## Settings menu hook

Add a menu/button handler wherever CUERipper exposes settings:

```csharp
AiSidecarBridge.ShowSettings();
```

The settings window contains the AI protocol, endpoint, model, encrypted API key, timeout, official-metadata services, NFS server, export path, mount point, mount options, local staging directory, mount behavior, and keep-local-copy behavior. There are no deployment-specific constants in the host hooks.

## Build the sidecar

```powershell
dotnet publish .\src\CUERipper.AI\CUERipper.AI.csproj `
  -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=false
```

Copy the complete publish directory next to `CUERipper.exe`; do not copy only the EXE because framework and package files may be required.
