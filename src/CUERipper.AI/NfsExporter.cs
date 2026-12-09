using System.Diagnostics;
using System.Text.RegularExpressions;

namespace CUERipper.AI;

public sealed class NfsExporter
{
    private static readonly Regex ServerPattern = new("^[A-Za-z0-9][A-Za-z0-9.-]*$", RegexOptions.Compiled);
    private readonly SettingsStore _store;

    public NfsExporter(SettingsStore? store = null) => _store = store ?? new SettingsStore();

    public async Task<string> ExportAlbumAsync(
        string sourceAlbumDirectory,
        DiscMetadata metadata,
        IProgress<string>? progress = null,
        CancellationToken cancellationToken = default)
    {
        if (!Directory.Exists(sourceAlbumDirectory)) throw new DirectoryNotFoundException(sourceAlbumDirectory);
        var settings = _store.Load();
        var errors = SettingsStore.Validate(settings, requireNfs: true, requireAi: false);
        if (errors.Count > 0) throw new InvalidOperationException(string.Join(Environment.NewLine, errors));

        var mountRoot = await EnsureMountedAsync(settings, progress, cancellationToken).ConfigureAwait(false);
        await VerifyWritableAsync(mountRoot, cancellationToken).ConfigureAwait(false);

        var artist = SafeName(string.IsNullOrWhiteSpace(metadata.AlbumArtist) ? "Unknown Artist" : metadata.AlbumArtist);
        var album = SafeName(string.IsNullOrWhiteSpace(metadata.AlbumTitle) ? "Unknown Album" : metadata.AlbumTitle);
        var year = metadata.ReleaseDate.Length >= 4 && metadata.ReleaseDate[..4].All(char.IsDigit) ? metadata.ReleaseDate[..4] : string.Empty;
        if (year.Length > 0) album += " (" + year + ")";

        var artistRoot = Path.Combine(mountRoot, artist);
        Directory.CreateDirectory(artistRoot);
        var destination = Path.Combine(artistRoot, album);
        if (Directory.Exists(destination))
            throw new IOException($"The destination album already exists: {destination}");

        var partial = Path.Combine(artistRoot, ".partial-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(partial);
        try
        {
            var files = Directory.EnumerateFiles(sourceAlbumDirectory, "*", SearchOption.AllDirectories).ToList();
            for (var index = 0; index < files.Count; index++)
            {
                cancellationToken.ThrowIfCancellationRequested();
                var source = files[index];
                var relative = Path.GetRelativePath(sourceAlbumDirectory, source);
                var target = Path.Combine(partial, relative);
                Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                progress?.Report($"Exporting {index + 1}/{files.Count}: {relative}");
                await CopyVerifiedAsync(source, target, cancellationToken).ConfigureAwait(false);
            }

            if (!string.IsNullOrWhiteSpace(metadata.CoverArtPath) && File.Exists(metadata.CoverArtPath))
            {
                var extension = Path.GetExtension(metadata.CoverArtPath).Equals(".png", StringComparison.OrdinalIgnoreCase) ? ".png" : ".jpg";
                await CopyVerifiedAsync(metadata.CoverArtPath, Path.Combine(partial, "folder" + extension), cancellationToken)
                    .ConfigureAwait(false);
            }
            File.WriteAllText(Path.Combine(partial, "metadata.json"),
                System.Text.Json.JsonSerializer.Serialize(metadata, new System.Text.Json.JsonSerializerOptions { WriteIndented = true }));
            Directory.Move(partial, destination);
            progress?.Report("NFS export completed.");

            if (!settings.KeepLocalCopy) Directory.Delete(sourceAlbumDirectory, recursive: true);
            PendingMetadataStore.Clear();
            return destination;
        }
        catch
        {
            if (Directory.Exists(partial)) Directory.Delete(partial, recursive: true);
            throw;
        }
    }

    public async Task<string> EnsureMountedAsync(AppSettings settings, IProgress<string>? progress, CancellationToken cancellationToken)
    {
        var mountPoint = NormalizeMountPoint(settings.NfsMountPoint);
        if (Directory.Exists(mountPoint)) return mountPoint;
        if (!settings.MountNfsWhenNeeded)
            throw new DirectoryNotFoundException($"The configured NFS mount is not available: {mountPoint}");
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Automatic NFS mounting is supported on Windows.");
        if (!ServerPattern.IsMatch(settings.NfsServer)) throw new InvalidOperationException("The NFS server name contains unsupported characters.");
        if (!settings.NfsExportPath.StartsWith('/')) throw new InvalidOperationException("The NFS export path must start with '/'.");

        progress?.Report("Mounting the configured NFS export…");
        var start = new ProcessStartInfo
        {
            FileName = "mount.exe",
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        if (!string.IsNullOrWhiteSpace(settings.NfsMountOptions))
        {
            start.ArgumentList.Add("-o");
            start.ArgumentList.Add(settings.NfsMountOptions.Trim());
        }
        start.ArgumentList.Add(settings.NfsServer.Trim() + ":" + settings.NfsExportPath.Trim());
        start.ArgumentList.Add(settings.NfsMountPoint.Trim());
        using var process = Process.Start(start) ?? throw new InvalidOperationException("Could not start the Windows NFS mount command.");
        var stdoutTask = process.StandardOutput.ReadToEndAsync(cancellationToken);
        var stderrTask = process.StandardError.ReadToEndAsync(cancellationToken);
        await process.WaitForExitAsync(cancellationToken).ConfigureAwait(false);
        var stdout = await stdoutTask.ConfigureAwait(false);
        var stderr = await stderrTask.ConfigureAwait(false);
        if (process.ExitCode != 0)
            throw new IOException($"NFS mount failed ({process.ExitCode}): {stderr}{stdout}".Trim());
        if (!Directory.Exists(mountPoint)) throw new DirectoryNotFoundException($"NFS mount completed but {mountPoint} is unavailable.");
        return mountPoint;
    }

    public static string NormalizeMountPoint(string mountPoint)
    {
        var trimmed = mountPoint.Trim();
        if (Regex.IsMatch(trimmed, "^[A-Za-z]:$")) return trimmed + Path.DirectorySeparatorChar;
        if (!Path.IsPathRooted(trimmed)) throw new InvalidOperationException("The NFS mount point must be a drive letter or absolute path.");
        return trimmed;
    }

    public static string SafeName(string value)
    {
        var invalid = Path.GetInvalidFileNameChars().ToHashSet();
        var cleaned = new string(value.Select(c => invalid.Contains(c) || char.IsControl(c) ? '_' : c).ToArray()).Trim().TrimEnd('.');
        return string.IsNullOrWhiteSpace(cleaned) ? "Unknown" : cleaned;
    }

    private static async Task CopyVerifiedAsync(string source, string destination, CancellationToken cancellationToken)
    {
        await using (var input = new FileStream(source, FileMode.Open, FileAccess.Read, FileShare.Read, 1024 * 1024, true))
        await using (var output = new FileStream(destination, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1024 * 1024, true))
            await input.CopyToAsync(output, cancellationToken).ConfigureAwait(false);
        if (new FileInfo(source).Length != new FileInfo(destination).Length)
            throw new IOException($"Copy verification failed for {Path.GetFileName(source)}.");
    }

    private static async Task VerifyWritableAsync(string root, CancellationToken cancellationToken)
    {
        var probe = Path.Combine(root, ".cueripper-ai-write-test-" + Guid.NewGuid().ToString("N"));
        try
        {
            await File.WriteAllTextAsync(probe, "ok", cancellationToken).ConfigureAwait(false);
            if (!File.Exists(probe)) throw new IOException("The NFS write test did not create a file.");
        }
        finally { if (File.Exists(probe)) File.Delete(probe); }
    }
}
