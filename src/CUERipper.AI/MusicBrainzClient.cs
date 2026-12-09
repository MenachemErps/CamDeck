using System.Net.Http.Headers;
using System.Text.Json;

namespace CUERipper.AI;

internal sealed class MusicBrainzClient
{
    private readonly HttpClient _http;
    private readonly Uri _baseUri;

    internal MusicBrainzClient(string baseUrl, HttpClient? httpClient = null)
    {
        if (!Uri.TryCreate(baseUrl.TrimEnd('/') + "/", UriKind.Absolute, out var baseUri))
            throw new ArgumentException("MusicBrainz base URL is invalid.", nameof(baseUrl));
        _baseUri = baseUri;
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("CUERipperAI", "1.0"));
        _http.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
    }

    internal async Task<DiscMetadata?> FindReleaseAsync(string artist, string album, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(album) && string.IsNullOrWhiteSpace(artist)) return null;
        var terms = new List<string>();
        if (!string.IsNullOrWhiteSpace(album)) terms.Add($"release:\"{EscapeQuery(album)}\"");
        if (!string.IsNullOrWhiteSpace(artist)) terms.Add($"artist:\"{EscapeQuery(artist)}\"");
        var searchUrl = new Uri(_baseUri, $"release/?query={Uri.EscapeDataString(string.Join(" AND ", terms))}&fmt=json&limit=10");
        using var searchResponse = await _http.GetAsync(searchUrl, cancellationToken).ConfigureAwait(false);
        searchResponse.EnsureSuccessStatusCode();
        using var searchJson = JsonDocument.Parse(await searchResponse.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false));
        var candidates = searchJson.RootElement.GetProperty("releases").EnumerateArray().ToList();
        if (candidates.Count == 0) return null;

        var best = candidates
            .Select(r => (Release: r.Clone(), Score: ScoreCandidate(r, artist, album)))
            .OrderByDescending(x => x.Score)
            .First();
        if (best.Score < 0.45) return null;
        var id = best.Release.GetProperty("id").GetString();
        if (string.IsNullOrWhiteSpace(id)) return null;
        return await GetReleaseAsync(id, cancellationToken).ConfigureAwait(false);
    }

    private async Task<DiscMetadata> GetReleaseAsync(string releaseId, CancellationToken cancellationToken)
    {
        var detailsUrl = new Uri(_baseUri,
            $"release/{Uri.EscapeDataString(releaseId)}?inc=artists+recordings+labels+release-groups&fmt=json");
        using var response = await _http.GetAsync(detailsUrl, cancellationToken).ConfigureAwait(false);
        response.EnsureSuccessStatusCode();
        using var json = JsonDocument.Parse(await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false));
        var root = json.RootElement;
        var metadata = new DiscMetadata
        {
            MusicBrainzReleaseId = releaseId,
            AlbumTitle = GetString(root, "title"),
            ReleaseDate = GetString(root, "date"),
            Country = GetString(root, "country"),
            Barcode = GetString(root, "barcode"),
            Confidence = 1
        };

        if (root.TryGetProperty("artist-credit", out var credits) && credits.ValueKind == JsonValueKind.Array)
            metadata.AlbumArtist = string.Concat(credits.EnumerateArray().Select(ReadArtistCredit)).Trim();

        if (root.TryGetProperty("label-info", out var labels) && labels.ValueKind == JsonValueKind.Array)
        {
            var labelInfo = labels.EnumerateArray().FirstOrDefault();
            if (labelInfo.ValueKind == JsonValueKind.Object)
            {
                metadata.CatalogNumber = GetString(labelInfo, "catalog-number");
                if (labelInfo.TryGetProperty("label", out var label) && label.ValueKind == JsonValueKind.Object)
                    metadata.Label = GetString(label, "name");
            }
        }

        var trackNumber = 1;
        if (root.TryGetProperty("media", out var media) && media.ValueKind == JsonValueKind.Array)
        {
            foreach (var medium in media.EnumerateArray())
            {
                if (!medium.TryGetProperty("tracks", out var tracks) || tracks.ValueKind != JsonValueKind.Array) continue;
                foreach (var track in tracks.EnumerateArray())
                {
                    var item = new TrackMetadata
                    {
                        Number = ParseTrackNumber(GetString(track, "number"), trackNumber),
                        Title = GetString(track, "title")
                    };
                    if (track.TryGetProperty("recording", out var recording) && recording.ValueKind == JsonValueKind.Object)
                        item.RecordingId = GetString(recording, "id");
                    if (track.TryGetProperty("artist-credit", out var trackCredits) && trackCredits.ValueKind == JsonValueKind.Array)
                        item.Artist = string.Concat(trackCredits.EnumerateArray().Select(ReadArtistCredit)).Trim();
                    metadata.Tracks.Add(item);
                    trackNumber++;
                }
            }
        }
        return metadata;
    }

    private static double ScoreCandidate(JsonElement release, string artist, string album)
    {
        var title = GetString(release, "title");
        var candidateArtist = string.Empty;
        if (release.TryGetProperty("artist-credit", out var credits) && credits.ValueKind == JsonValueKind.Array)
            candidateArtist = string.Concat(credits.EnumerateArray().Select(ReadArtistCredit));
        var titleScore = Similarity(Normalize(album), Normalize(title));
        var artistScore = Similarity(Normalize(artist), Normalize(candidateArtist));
        return string.IsNullOrWhiteSpace(artist) ? titleScore : (titleScore * 0.65 + artistScore * 0.35);
    }

    public static double Similarity(string left, string right)
    {
        if (left == right) return 1;
        if (left.Length == 0 || right.Length == 0) return 0;
        var distance = Levenshtein(left, right);
        return 1d - (double)distance / Math.Max(left.Length, right.Length);
    }

    public static string Normalize(string value)
    {
        var chars = value.ToLowerInvariant().Where(char.IsLetterOrDigit).ToArray();
        return new string(chars);
    }

    private static int Levenshtein(string left, string right)
    {
        var previous = Enumerable.Range(0, right.Length + 1).ToArray();
        for (var i = 1; i <= left.Length; i++)
        {
            var current = new int[right.Length + 1];
            current[0] = i;
            for (var j = 1; j <= right.Length; j++)
                current[j] = Math.Min(Math.Min(current[j - 1] + 1, previous[j] + 1),
                    previous[j - 1] + (left[i - 1] == right[j - 1] ? 0 : 1));
            previous = current;
        }
        return previous[right.Length];
    }

    private static string ReadArtistCredit(JsonElement credit)
    {
        var name = GetString(credit, "name");
        var join = GetString(credit, "joinphrase");
        if (string.IsNullOrWhiteSpace(name) && credit.TryGetProperty("artist", out var artist)) name = GetString(artist, "name");
        return name + join;
    }

    private static string GetString(JsonElement element, string property) =>
        element.TryGetProperty(property, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() ?? string.Empty : string.Empty;

    private static int ParseTrackNumber(string value, int fallback) => int.TryParse(value, out var number) ? number : fallback;
    private static string EscapeQuery(string value) => value.Replace("\\", "\\\\").Replace("\"", "\\\"");
}

internal sealed class CoverArtClient
{
    private readonly HttpClient _http;
    private readonly Uri _baseUri;

    internal CoverArtClient(string baseUrl, HttpClient? httpClient = null)
    {
        if (!Uri.TryCreate(baseUrl.TrimEnd('/') + "/", UriKind.Absolute, out var baseUri))
            throw new ArgumentException("Cover Art Archive base URL is invalid.", nameof(baseUrl));
        _baseUri = baseUri;
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("CUERipperAI", "1.0"));
    }

    internal async Task<string> DownloadFrontAsync(string releaseId, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(releaseId)) return string.Empty;
        using var response = await _http.GetAsync(new Uri(_baseUri, $"release/{Uri.EscapeDataString(releaseId)}/front-500"),
            HttpCompletionOption.ResponseHeadersRead, cancellationToken).ConfigureAwait(false);
        if (response.StatusCode == System.Net.HttpStatusCode.NotFound) return string.Empty;
        response.EnsureSuccessStatusCode();
        var directory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CUERipperAI", "covers");
        Directory.CreateDirectory(directory);
        var mediaType = response.Content.Headers.ContentType?.MediaType;
        var extension = mediaType == "image/png" ? ".png" : ".jpg";
        var path = Path.Combine(directory, releaseId + extension);
        await using var source = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
        await using var destination = File.Create(path);
        await source.CopyToAsync(destination, cancellationToken).ConfigureAwait(false);
        return path;
    }
}
