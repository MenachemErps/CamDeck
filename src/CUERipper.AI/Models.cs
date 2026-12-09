using System.Text.Json.Serialization;

namespace CUERipper.AI;

public enum AiProviderKind
{
    OpenAiCompatible,
    Anthropic,
    Gemini
}

public sealed class AppSettings
{
    public AiProviderKind AiProvider { get; set; } = AiProviderKind.OpenAiCompatible;
    public string AiBaseUrl { get; set; } = string.Empty;
    public string AiModel { get; set; } = string.Empty;
    public string ApiKeyCiphertext { get; set; } = string.Empty;
    public int AiTimeoutSeconds { get; set; } = 90;

    public string MusicBrainzBaseUrl { get; set; } = "https://musicbrainz.org/ws/2";
    public string CoverArtBaseUrl { get; set; } = "https://coverartarchive.org";

    public string NfsServer { get; set; } = string.Empty;
    public string NfsExportPath { get; set; } = string.Empty;
    public string NfsMountPoint { get; set; } = string.Empty;
    public string NfsMountOptions { get; set; } = string.Empty;
    public bool MountNfsWhenNeeded { get; set; } = true;
    public bool KeepLocalCopy { get; set; } = true;
    public string LocalRipStagingPath { get; set; } = string.Empty;
}

public sealed class DiscMetadata
{
    public string AlbumTitle { get; set; } = string.Empty;
    public string AlbumArtist { get; set; } = string.Empty;
    public string AlbumArtistSort { get; set; } = string.Empty;
    public string ReleaseDate { get; set; } = string.Empty;
    public string Label { get; set; } = string.Empty;
    public string CatalogNumber { get; set; } = string.Empty;
    public string Barcode { get; set; } = string.Empty;
    public string Country { get; set; } = string.Empty;
    public string MusicBrainzReleaseId { get; set; } = string.Empty;
    public string CoverArtPath { get; set; } = string.Empty;
    public List<TrackMetadata> Tracks { get; set; } = new();
    public List<string> VisibleText { get; set; } = new();
    public List<string> Warnings { get; set; } = new();
    public double Confidence { get; set; }

    [JsonIgnore]
    public bool HasIdentity => !string.IsNullOrWhiteSpace(AlbumTitle) || !string.IsNullOrWhiteSpace(AlbumArtist);
}

public sealed class TrackMetadata
{
    public int Number { get; set; }
    public string Title { get; set; } = string.Empty;
    public string Artist { get; set; } = string.Empty;
    public string RecordingId { get; set; } = string.Empty;
}

internal sealed class AiCoverResponse
{
    [JsonPropertyName("album_title")]
    public string AlbumTitle { get; set; } = string.Empty;

    [JsonPropertyName("album_artist")]
    public string AlbumArtist { get; set; } = string.Empty;

    [JsonPropertyName("release_date")]
    public string ReleaseDate { get; set; } = string.Empty;

    [JsonPropertyName("label")]
    public string Label { get; set; } = string.Empty;

    [JsonPropertyName("catalog_number")]
    public string CatalogNumber { get; set; } = string.Empty;

    [JsonPropertyName("barcode")]
    public string Barcode { get; set; } = string.Empty;

    [JsonPropertyName("country")]
    public string Country { get; set; } = string.Empty;

    [JsonPropertyName("track_names")]
    public List<string> TrackNames { get; set; } = new();

    [JsonPropertyName("visible_text")]
    public List<string> VisibleText { get; set; } = new();

    [JsonPropertyName("warnings")]
    public List<string> Warnings { get; set; } = new();

    [JsonPropertyName("confidence")]
    public double Confidence { get; set; }
}
