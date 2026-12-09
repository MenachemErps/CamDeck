using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text;
using System.Text.Json;

namespace CUERipper.AI;

internal interface IAiCoverProvider
{
    Task<AiCoverResponse> AnalyzeAsync(byte[] image, string mediaType, CancellationToken cancellationToken);
}

internal static class AiProviderFactory
{
    internal static IAiCoverProvider Create(AppSettings settings, string apiKey, HttpClient? httpClient = null)
    {
        if (string.IsNullOrWhiteSpace(apiKey)) throw new InvalidOperationException("Configure an API key in AI & NFS Settings.");
        if (string.IsNullOrWhiteSpace(settings.AiBaseUrl)) throw new InvalidOperationException("Configure the AI provider base URL.");
        if (string.IsNullOrWhiteSpace(settings.AiModel)) throw new InvalidOperationException("Configure the AI model.");

        var client = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(settings.AiTimeoutSeconds) };
        return settings.AiProvider switch
        {
            AiProviderKind.OpenAiCompatible => new OpenAiCompatibleProvider(client, settings.AiBaseUrl, settings.AiModel, apiKey),
            AiProviderKind.Anthropic => new AnthropicProvider(client, settings.AiBaseUrl, settings.AiModel, apiKey),
            AiProviderKind.Gemini => new GeminiProvider(client, settings.AiBaseUrl, settings.AiModel, apiKey),
            _ => throw new NotSupportedException($"Unsupported AI provider: {settings.AiProvider}")
        };
    }
}

internal abstract class AiCoverProviderBase
{
    protected const string AnalysisPrompt = """
        Analyze this photograph of a physical audio CD cover, booklet, tray card, or disc.
        Transcribe visible text and identify the release only when supported by the image.
        Do not invent missing facts. A later MusicBrainz lookup will verify label, release and tracks.
        Return one JSON object only, with this exact shape:
        {
          "album_title":"",
          "album_artist":"",
          "release_date":"",
          "label":"",
          "catalog_number":"",
          "barcode":"",
          "country":"",
          "track_names":[],
          "visible_text":[],
          "warnings":[],
          "confidence":0.0
        }
        Put track titles in printed order. Use an empty string or empty array when unknown.
        Confidence must be between 0 and 1. Mention blur, glare, cropping, ambiguity, or handwriting in warnings.
        """;

    protected static Uri Endpoint(string baseUrl, string relative)
    {
        var normalized = baseUrl.TrimEnd('/') + "/";
        return new Uri(new Uri(normalized, UriKind.Absolute), relative.TrimStart('/'));
    }

    protected static AiCoverResponse Parse(string text)
    {
        var result = JsonSerializer.Deserialize<AiCoverResponse>(JsonHelpers.ExtractJsonObject(text),
            new JsonSerializerOptions { PropertyNameCaseInsensitive = true });
        if (result is null) throw new InvalidDataException("The AI response could not be parsed.");
        result.Confidence = Math.Clamp(result.Confidence, 0, 1);
        result.TrackNames ??= new List<string>();
        result.VisibleText ??= new List<string>();
        result.Warnings ??= new List<string>();
        return result;
    }

    protected static async Task<string> EnsureSuccessAsync(HttpResponseMessage response, CancellationToken cancellationToken)
    {
        var body = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode)
            throw new HttpRequestException($"AI provider returned {(int)response.StatusCode} {response.ReasonPhrase}: {Truncate(body, 800)}");
        return body;
    }

    private static string Truncate(string value, int max) => value.Length <= max ? value : value[..max] + "…";
}

internal sealed class OpenAiCompatibleProvider : AiCoverProviderBase, IAiCoverProvider
{
    private readonly HttpClient _http;
    private readonly string _baseUrl;
    private readonly string _model;
    private readonly string _apiKey;

    internal OpenAiCompatibleProvider(HttpClient http, string baseUrl, string model, string apiKey) =>
        (_http, _baseUrl, _model, _apiKey) = (http, baseUrl, model, apiKey);

    public async Task<AiCoverResponse> AnalyzeAsync(byte[] image, string mediaType, CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, Endpoint(_baseUrl, "chat/completions"));
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _apiKey);
        request.Content = JsonContent.Create(new
        {
            model = _model,
            temperature = 0,
            response_format = new { type = "json_object" },
            messages = new object[]
            {
                new { role = "system", content = "You extract factual music-release metadata from user-supplied images." },
                new
                {
                    role = "user",
                    content = new object[]
                    {
                        new { type = "text", text = AnalysisPrompt },
                        new { type = "image_url", image_url = new { url = $"data:{mediaType};base64,{Convert.ToBase64String(image)}" } }
                    }
                }
            }
        });
        using var response = await _http.SendAsync(request, cancellationToken).ConfigureAwait(false);
        using var json = JsonDocument.Parse(await EnsureSuccessAsync(response, cancellationToken).ConfigureAwait(false));
        return Parse(JsonHelpers.ReadOpenAiText(json));
    }
}

internal sealed class AnthropicProvider : AiCoverProviderBase, IAiCoverProvider
{
    private readonly HttpClient _http;
    private readonly string _baseUrl;
    private readonly string _model;
    private readonly string _apiKey;

    internal AnthropicProvider(HttpClient http, string baseUrl, string model, string apiKey) =>
        (_http, _baseUrl, _model, _apiKey) = (http, baseUrl, model, apiKey);

    public async Task<AiCoverResponse> AnalyzeAsync(byte[] image, string mediaType, CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, Endpoint(_baseUrl, "v1/messages"));
        request.Headers.TryAddWithoutValidation("x-api-key", _apiKey);
        request.Headers.TryAddWithoutValidation("anthropic-version", "2023-06-01");
        request.Content = JsonContent.Create(new
        {
            model = _model,
            max_tokens = 1800,
            temperature = 0,
            messages = new[]
            {
                new
                {
                    role = "user",
                    content = new object[]
                    {
                        new { type = "image", source = new { type = "base64", media_type = mediaType, data = Convert.ToBase64String(image) } },
                        new { type = "text", text = AnalysisPrompt }
                    }
                }
            }
        });
        using var response = await _http.SendAsync(request, cancellationToken).ConfigureAwait(false);
        using var json = JsonDocument.Parse(await EnsureSuccessAsync(response, cancellationToken).ConfigureAwait(false));
        return Parse(JsonHelpers.ReadAnthropicText(json));
    }
}

internal sealed class GeminiProvider : AiCoverProviderBase, IAiCoverProvider
{
    private readonly HttpClient _http;
    private readonly string _baseUrl;
    private readonly string _model;
    private readonly string _apiKey;

    internal GeminiProvider(HttpClient http, string baseUrl, string model, string apiKey) =>
        (_http, _baseUrl, _model, _apiKey) = (http, baseUrl, model, apiKey);

    public async Task<AiCoverResponse> AnalyzeAsync(byte[] image, string mediaType, CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post,
            Endpoint(_baseUrl, $"models/{Uri.EscapeDataString(_model)}:generateContent"));
        request.Headers.TryAddWithoutValidation("x-goog-api-key", _apiKey);
        request.Content = JsonContent.Create(new
        {
            generationConfig = new { temperature = 0, responseMimeType = "application/json" },
            contents = new[]
            {
                new
                {
                    role = "user",
                    parts = new object[]
                    {
                        new { text = AnalysisPrompt },
                        new { inlineData = new { mimeType = mediaType, data = Convert.ToBase64String(image) } }
                    }
                }
            }
        });
        using var response = await _http.SendAsync(request, cancellationToken).ConfigureAwait(false);
        using var json = JsonDocument.Parse(await EnsureSuccessAsync(response, cancellationToken).ConfigureAwait(false));
        return Parse(JsonHelpers.ReadGeminiText(json));
    }
}
