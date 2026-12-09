# Security

- Never commit an AI API key, NFS credential, or private endpoint to this repository.
- Enter deployment values only in the application's settings screen.
- The API key is encrypted for the current Windows user with DPAPI before it is stored under `%APPDATA%\CUERipperAI\settings.json`.
- Review downloaded build artifacts and their `build-manifest.json` before deployment.
- Report a suspected vulnerability privately to the repository owner rather than opening a public issue containing secrets.
