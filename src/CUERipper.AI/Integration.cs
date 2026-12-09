namespace CUERipper.AI;

public interface ITrackMetadataTarget
{
    string Title { get; set; }
    string Artist { get; set; }
}

public interface IAlbumMetadataTarget
{
    string AlbumTitle { get; set; }
    string AlbumArtist { get; set; }
    string ReleaseDate { get; set; }
    string Label { get; set; }
    string CatalogNumber { get; set; }
    string Barcode { get; set; }
    IList<ITrackMetadataTarget> Tracks { get; }
    void SetCoverArt(string imagePath);
}

public static class AiFeatureController
{
    public static DiscMetadata? CaptureBeforeDiscInsertion(IWin32Window? owner, DiscMetadata? currentlyKnown = null)
    {
        using var dialog = new PreInsertForm(currentlyKnown);
        return dialog.ShowDialog(owner) == DialogResult.OK ? dialog.Result : null;
    }

    public static void ApplyOnlyMissing(IAlbumMetadataTarget target, DiscMetadata metadata)
    {
        target.AlbumTitle = First(target.AlbumTitle, metadata.AlbumTitle);
        target.AlbumArtist = First(target.AlbumArtist, metadata.AlbumArtist);
        target.ReleaseDate = First(target.ReleaseDate, metadata.ReleaseDate);
        target.Label = First(target.Label, metadata.Label);
        target.CatalogNumber = First(target.CatalogNumber, metadata.CatalogNumber);
        target.Barcode = First(target.Barcode, metadata.Barcode);
        for (var index = 0; index < Math.Min(target.Tracks.Count, metadata.Tracks.Count); index++)
        {
            target.Tracks[index].Title = First(target.Tracks[index].Title, metadata.Tracks[index].Title);
            target.Tracks[index].Artist = First(target.Tracks[index].Artist, metadata.Tracks[index].Artist, metadata.AlbumArtist);
        }
        if (!string.IsNullOrWhiteSpace(metadata.CoverArtPath) && File.Exists(metadata.CoverArtPath))
            target.SetCoverArt(metadata.CoverArtPath);
    }

    public static Task<string> ExportCompletedRipAsync(
        string completedAlbumDirectory,
        DiscMetadata metadata,
        IProgress<string>? progress = null,
        CancellationToken cancellationToken = default) =>
        new NfsExporter().ExportAlbumAsync(completedAlbumDirectory, metadata, progress, cancellationToken);

    private static string First(params string?[] values) => values.FirstOrDefault(v => !string.IsNullOrWhiteSpace(v))?.Trim() ?? string.Empty;
}

public sealed class ReflectionAlbumMetadataTarget : IAlbumMetadataTarget
{
    private readonly object _album;
    private readonly Action<string> _coverSetter;
    private readonly List<ITrackMetadataTarget> _tracks;

    public ReflectionAlbumMetadataTarget(object albumMetadata, IEnumerable<object> tracks, Action<string> coverSetter)
    {
        _album = albumMetadata ?? throw new ArgumentNullException(nameof(albumMetadata));
        _coverSetter = coverSetter ?? throw new ArgumentNullException(nameof(coverSetter));
        _tracks = tracks.Select(track => (ITrackMetadataTarget)new ReflectionTrackMetadataTarget(track)).ToList();
    }

    public string AlbumTitle { get => Get(_album, "Title", "AlbumTitle"); set => Set(_album, value, "Title", "AlbumTitle"); }
    public string AlbumArtist { get => Get(_album, "Artist", "AlbumArtist"); set => Set(_album, value, "Artist", "AlbumArtist"); }
    public string ReleaseDate { get => Get(_album, "ReleaseDate", "Year", "Date"); set => Set(_album, value, "ReleaseDate", "Year", "Date"); }
    public string Label { get => Get(_album, "Label", "Publisher"); set => Set(_album, value, "Label", "Publisher"); }
    public string CatalogNumber { get => Get(_album, "CatalogNumber", "Catalog"); set => Set(_album, value, "CatalogNumber", "Catalog"); }
    public string Barcode { get => Get(_album, "Barcode", "UPC", "EAN"); set => Set(_album, value, "Barcode", "UPC", "EAN"); }
    public IList<ITrackMetadataTarget> Tracks => _tracks;
    public void SetCoverArt(string imagePath) => _coverSetter(imagePath);

    internal static string Get(object target, params string[] candidates)
    {
        foreach (var name in candidates)
        {
            var property = target.GetType().GetProperty(name);
            if (property?.CanRead == true) return property.GetValue(target)?.ToString() ?? string.Empty;
        }
        return string.Empty;
    }

    internal static void Set(object target, string value, params string[] candidates)
    {
        foreach (var name in candidates)
        {
            var property = target.GetType().GetProperty(name);
            if (property?.CanWrite != true) continue;
            if (property.PropertyType == typeof(string)) { property.SetValue(target, value); return; }
            if (property.PropertyType == typeof(int) && int.TryParse(value.Length >= 4 ? value[..4] : value, out var number))
            { property.SetValue(target, number); return; }
        }
    }

    private sealed class ReflectionTrackMetadataTarget : ITrackMetadataTarget
    {
        private readonly object _track;
        internal ReflectionTrackMetadataTarget(object track) => _track = track;
        public string Title { get => Get(_track, "Title", "TrackTitle"); set => Set(_track, value, "Title", "TrackTitle"); }
        public string Artist { get => Get(_track, "Artist", "TrackArtist"); set => Set(_track, value, "Artist", "TrackArtist"); }
    }
}
