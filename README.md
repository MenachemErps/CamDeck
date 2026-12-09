# CUERipper AI + NFS fork — GitHub-ready source package

This repository is the upload-ready source package for an AI-assisted Windows CD-ripping fork based on [CUETools / CUERipper](https://github.com/gchudov/cuetools.net).

It contains the complete custom AI/NFS source, bridge, tests, reproducible upstream lock, Windows build scripts, and GitHub Actions workflow. The workflow checks out the pinned CUETools revision during CI so the original GPL project and its submodules are built from their authoritative source instead of duplicating a large generated snapshot in this repository.

## Upload and build

1. Extract the ZIP.
2. Create an empty GitHub repository.
3. Upload the **contents** of this `CUERipper-AI-Fork` folder to the repository root. Do not upload only the ZIP file.
4. Commit the files, including the hidden `.github` folder.
5. Open **Actions → Build CUERipper AI Fork**.

Every push and pull request starts a Windows build. A successful run produces the downloadable artifact `CUERipper-AI-Windows-x64`. See [BUILDING.md](BUILDING.md) for local build commands and details.

## Included AI workflow

- A pre-insert dialog asks the user to photograph the CD cover before inserting the disc.
- The user can open Windows Camera or choose a JPEG, PNG, WebP, or GIF.
- Vision analysis supports user-configured OpenAI-compatible, Anthropic, and Gemini APIs.
- Visible artist, album, date, label, catalog number, barcode, track titles, and other printed text are extracted as suggestions.
- MusicBrainz is used as a second-stage release lookup for official release metadata and track lists.
- Cover Art Archive is used for official front cover art when available.
- Existing ripper metadata has priority; verified release data fills blanks next; unverified AI observations are the final fallback.
- Metadata is presented for review and editing before use.
- Completed albums can be exported transactionally to a configured Windows NFS mount. Export uses a `.partial-*` directory, verifies copied file sizes, and renames only after success.

## Runtime configuration

No deployment value is hard-coded. Configure these in the app:

- AI provider protocol
- AI base URL and vision model
- API key
- AI timeout
- MusicBrainz and Cover Art Archive endpoints
- NFS server and export path
- Windows NFS mount point and mount options
- Local staging directory
- Automatic mount behavior
- Keep-local-copy behavior

The API key is protected with Windows DPAPI for the current user. Only encrypted ciphertext is stored in `%APPDATA%\CUERipperAI\settings.json`.

## Repository layout

| Path | Purpose |
|---|---|
| `.github/workflows/*.yml` or `*.yaml` | Windows CI build, test, publish, and artifact upload (the included file is `build.yml`, but static checks accept any workflow filename) |
| `src/CUERipper.AI` | .NET 8 Windows Forms AI/settings/NFS sidecar |
| `integration/LegacyBridge.cs` | .NET Framework bridge used by the CUERipper host |
| `integration/CUERipper.AI.LegacyBridge.csproj` | Compile validation for the legacy bridge |
| `tests/CUERipper.AI.Tests` | Metadata, matching, parsing, and path-safety tests |
| `scripts/Prepare-Upstream.ps1` | Applies required third-party upstream patches |
| `scripts/Build-Upstream.ps1` | Builds pinned CUERipper and dependencies |
| `scripts/Collect-Release.ps1` | Creates the runnable Windows artifact |
| `UPSTREAM.lock.json` | Exact upstream repository and commit |

## Metadata precedence and safety

1. Preserve nonblank metadata already found by CUERipper/CDDB/MusicBrainz.
2. Fill remaining blanks from a verified MusicBrainz release.
3. Fill any remaining blanks from user-reviewed AI observations.
4. Never generate album art; use only art associated with the matched release.
5. Never overwrite an existing destination album directory.
6. Never remove the local rip unless export completed successfully and **Keep local copy** is disabled.

## License

The upstream project is GPL-licensed. This fork package is distributed under GPL-2.0-only for compatibility. See [LICENSE](LICENSE), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), and [UPSTREAM.md](UPSTREAM.md).
