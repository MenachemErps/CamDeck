using System.Text.Json;

namespace CUERipper.AI;

internal static class JsonHelpers
{
    internal static string ExtractJsonObject(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) throw new InvalidDataException("The AI provider returned an empty response.");
        var trimmed = text.Trim();
        if (trimmed.StartsWith("```", StringComparison.Ordinal))
        {
            var firstNewLine = trimmed.IndexOf('\n');
            var closing = trimmed.LastIndexOf("```", StringComparison.Ordinal);
            if (firstNewLine >= 0 && closing > firstNewLine) trimmed = trimmed[(firstNewLine + 1)..closing].Trim();
        }
        var start = trimmed.IndexOf('{');
        var end = trimmed.LastIndexOf('}');
        if (start < 0 || end <= start) throw new InvalidDataException("The AI response did not contain a JSON object.");
        return trimmed[start..(end + 1)];
    }

    internal static string ReadOpenAiText(JsonDocument document)
    {
        var content = document.RootElement.GetProperty("choices")[0].GetProperty("message").GetProperty("content");
        if (content.ValueKind == JsonValueKind.String) return content.GetString() ?? string.Empty;
        if (content.ValueKind == JsonValueKind.Array)
            return string.Join("", content.EnumerateArray()
                .Where(p => p.TryGetProperty("text", out _))
                .Select(p => p.GetProperty("text").GetString()));
        return string.Empty;
    }

    internal static string ReadAnthropicText(JsonDocument document) => string.Join("",
        document.RootElement.GetProperty("content").EnumerateArray()
            .Where(p => p.TryGetProperty("text", out _))
            .Select(p => p.GetProperty("text").GetString()));

    internal static string ReadGeminiText(JsonDocument document) => string.Join("",
        document.RootElement.GetProperty("candidates")[0].GetProperty("content").GetProperty("parts")
            .EnumerateArray().Where(p => p.TryGetProperty("text", out _))
            .Select(p => p.GetProperty("text").GetString()));
}
