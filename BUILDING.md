# Building

## GitHub Actions (recommended)

1. Create an empty GitHub repository.
2. Extract this ZIP locally.
3. Upload the **contents** of the `CUERipper-AI-Fork` folder to the repository root, including `.github`.
4. Commit to any branch.
5. Open the repository's **Actions** tab and select **Build CUERipper AI Fork**.

The workflow automatically checks out the CUETools source at the commit recorded in `UPSTREAM.lock.json`, initializes its submodules, applies its required third-party patches, builds the AI projects and tests, builds CUERipper on Windows, publishes the .NET 8 Windows sidecar, and uploads a `CUERipper-AI-Windows-x64` build artifact.

No API key, AI endpoint, AI model, NFS server, NFS export path, or mount point is needed at build time. Those values are entered in the app settings at runtime.

## Local Windows build

Prerequisites:

- Windows 10 or 11
- Git
- Visual Studio 2022 with the .NET desktop development workload and MSBuild
- .NET 8 SDK
- Python 3.10 or newer for repository checks

Run:

```powershell
# From this repository's root
python .\scripts\static_checks.py

dotnet restore .\CUERipper-AI.sln
dotnet build .\CUERipper-AI.sln -c Release
dotnet test .\tests\CUERipper.AI.Tests\CUERipper.AI.Tests.csproj -c Release --no-build

git clone https://github.com/gchudov/cuetools.net.git .\upstream
git -C .\upstream checkout f2ec33486c233827c39d782111bbcb657f24a7e9
git -C .\upstream submodule update --init --recursive
.\scripts\Prepare-Upstream.ps1 -UpstreamRoot .\upstream
.\scripts\Build-Upstream.ps1 -UpstreamRoot .\upstream -Configuration Release

dotnet publish .\src\CUERipper.AI\CUERipper.AI.csproj `
  -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=false -o .\artifacts\sidecar

.\scripts\Collect-Release.ps1 `
  -UpstreamRoot .\upstream `
  -SidecarPublish .\artifacts\sidecar `
  -Output .\artifacts\CUERipper-AI-Windows-x64
```

## Reproducibility

The upstream revision is pinned. Do not replace it with `master` without reviewing upstream changes, updating `UPSTREAM.lock.json`, and running the Windows workflow. The generated runtime artifact contains `build-manifest.json` with the exact upstream commit.
