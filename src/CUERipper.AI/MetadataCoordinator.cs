using System.Text.Json;

namespace CUERipper.AI;

public sealed class MetadataCoordinator
{
    private readonly SettingsStore _store;

    public MetadataCoordinator(SettingsStore? store = null) => _store = store ?? new SettingsStore();

    public async Task<DiscMetadata> AnalyzeAndEnrichAsync(
        string imagePath,
        DiscMetadata? discMetadata,
        IProgress<string>? progress = null,
        CancellationToken cancellationToken = default)
    {
        if (!File.Exists(imagePath)) throw new FileNotFoundException("The selected cover photo does not exist.", imagePath);
        var settings = _store.Load();
        var errors = SettingsStore.Validate(settings, requireNfs: false).ToList();
        var apiKey = _store.GetApiKey(settings);
        if (string.IsNullOrWhiteSpace(apiKey)) errors.Add("Configure an API key in AI & NFS Settings.");
        if (errors.Count > 0) throw new InvalidOperationException(string.Join(Environment.NewLine, errors));

        progress?.Report("Sending the cover photo to the configured AI provider…");
        var image = await File.ReadAllBytesAsync(imagePath, cancellationToken).ConfigureAwait(false);
        var mediaType = MediaTypeFor(imagePath);
        var ai = await AiProviderFactory.Create(settings, apiKey)
            .AnalyzeAsync(image, mediaType, cancellationToken).ConfigureAwait(false);
        var aiMetadata = FromAi(ai);

        DiscMetadata? official = null;
        if (aiMetadata.HasIdentity)
        {
            progress?.Report("Checking MusicBrainz for an official release, label, and track list…");
            try
            {
                official = await new MusicBrainzClient(settings.MusicBrainzBaseUrl)
                    .FindReleaseAsync(aiMetadata.AlbumArtist, aiMetadata.AlbumTitle, cancellationToken)
                    .ConfigureAwait(false);
            }
            catch (Exception ex) when (ex is HttpRequestException or JsonException or TaskCanceledException)
            {
                aiMetadata.Warnings.Add("Official MusicBrainz lookup failed: " + ex.Message);
            }
        }

        var merged = Merge(discMetadata, official, aiMetadata);
        if (official is not null && !string.IsNullOrWhiteSpace(official.MusicBrainzReleaseId))
        {
            progress?.Report("Downloading the official front cover when available…");
            try
            {
                merged.CoverArtPath = await new CoverArtClient(settings.CoverArtBaseUrl)
                    .DownloadFrontAsync(official.MusicBrainzReleaseId, cancellationToken).ConfigureAwait(false);
            }
            catch (Exception ex) when (ex is HttpRequestException or IOException or TaskCanceledException)
            {
                merged.Warnings.Add("Official cover download failed: " + ex.Message);
            }
        }
        PendingMetadataStore.Save(merged);
        progress?.Report("Metadata is ready for review.");
        return merged;
    }

    public static DiscMetadata Merge(DiscMetadata? disc, DiscMetadata? official, DiscMetadata ai)
    {
        disc ??= new DiscMetadata();
        var merged = new DiscMetadata
        {
            AlbumTitle = First(disc.AlbumTitle, official?.AlbumTitle, ai.AlbumTitle),
            AlbumArtist = First(disc.AlbumArtist, official?.AlbumArtist, ai.AlbumArtist),
            AlbumArtistSort = First(disc.AlbumArtistSort, official?.AlbumArtistSort, ai.AlbumArtistSort),
            ReleaseDate = First(disc.ReleaseDate, official?.ReleaseDate, ai.ReleaseDate),
            Label = First(disc.Label, official?.Label, ai.Label),
            CatalogNumber = First(disc.CatalogNumber, official?.CatalogNumber, ai.CatalogNumber),
            Barcode = First(disc.Barcode, official?.Barcode, ai.Barcode),
            Country = First(disc.Country, official?.Country, ai.Country),
            MusicBrainzReleaseId = First(disc.MusicBrainzReleaseId, official?.MusicBrainzReleaseId, ai.MusicBrainzReleaseId),
            CoverArtPath = First(disc.CoverArtPath, official?.CoverArtPath, ai.CoverArtPath),
            Confidence = official is not null ? 1 : ai.Confidence,
            VisibleText = ai.VisibleText.Distinct(StringComparer.OrdinalIgnoreCase).ToList(),
            Warnings = ai.Warnings.ToList()
        };
        MergeTracks(merged, disc.Tracks, official?.Tracks, ai.Tracks);
        return merged;
    }

    private static void MergeTracks(DiscMetadata target, List<TrackMetadata> disc, List<TrackMetadata>? official, List<TrackMetadata> ai)
    {
        var count = Math.Max(disc.Count, Math.Max(official?.Count ?? 0, ai.Count));
        for (var index = 0; index < count; index++)
        {
            var d = At(disc, index);
            var o = At(official, index);
            var a = At(ai, index);
            target.Tracks.Add(new TrackMetadata
            {
                Number = d?.Number > 0 ? d.Number : o?.Number > 0 ? o.Number : a?.Number > 0 ? a.Number : index + 1,
                Title = First(d?.Title, o?.Title, a?.Title),
                Artist = First(d?.Artist, o?.Artist, a?.Artist, target.AlbumArtist),
                RecordingId = First(d?.RecordingId, o?.RecordingId, a?.RecordingId)
            });
        }
    }

    private static TrackMetadata? At(List<TrackMetadata>? tracks, int index) => tracks is not null && index < tracks.Count ? tracks[index] : null;
    private static string First(params string?[] values) => values.FirstOrDefault(v => !string.IsNullOrWhiteSpace(v))?.Trim() ?? string.Empty;

    private static DiscMetadata FromAi(AiCoverResponse ai) => new()
    {
        AlbumTitle = ai.AlbumTitle.Trim(),
        AlbumArtist = ai.AlbumArtist.Trim(),
        ReleaseDate = ai.ReleaseDate.Trim(),
        Label = ai.Label.Trim(),
        CatalogNumber = ai.CatalogNumber.Trim(),
        Barcode = ai.Barcode.Trim(),
        Country = ai.Country.Trim(),
        Tracks = ai.TrackNames.Where(t => !string.IsNullOrWhiteSpace(t))
            .Select((title, index) => new TrackMetadata { Number = index + 1, Title = title.Trim() }).ToList(),
        VisibleText = ai.VisibleText,
        Warnings = ai.Warnings,
        Confidence = ai.Confidence
    };

    private static string MediaTypeFor(string path) => Path.GetExtension(path).ToLowerInvariant() switch
    {
        ".png" => "image/png",
        ".webp" => "image/webp",
        ".gif" => "image/gif",
        _ => "image/jpeg"
    };
}

public static class PendingMetadataStore
{
    private static string DirectoryPath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CUERipperAI");
    public static string FilePath => Path.Combine(DirectoryPath, "pending-metadata.json");

    public static void Save(DiscMetadata metadata)
    {
        Directory.CreateDirectory(DirectoryPath);
        var temporary = FilePath + ".tmp";
        File.WriteAllText(temporary, JsonSerializer.Serialize(metadata, new JsonSerializerOptions { WriteIndented = true }));
        File.Move(temporary, FilePath, true);
    }

    public static DiscMetadata? Load()
    {
        if (!File.Exists(FilePath)) return null;
        try { return JsonSerializer.Deserialize<DiscMetadata>(File.ReadAllText(FilePath)); }
        catch (JsonException) { return null; }
    }

    public static void Clear() { if (File.Exists(FilePath)) File.Delete(FilePath); }
}
