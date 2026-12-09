# Upstream base

- Project: CUETools / CUERipper
- Repository: https://github.com/gchudov/cuetools.net
- Selected application: `CUERipper`
- Pinned revision: `f2ec33486c233827c39d782111bbcb657f24a7e9`
- Upstream license files: `GPL.txt` and `License.txt`

The exact revision is also machine-readable in `UPSTREAM.lock.json` and is repeated in the GitHub Actions checkout step. The CI workflow checks out submodules recursively, applies the patches documented by upstream, and builds the Windows CUERipper project before assembling the artifact with the AI sidecar.

When updating upstream, change the lock file and workflow together, review all third-party patch results, and run the complete Windows workflow before merging.
