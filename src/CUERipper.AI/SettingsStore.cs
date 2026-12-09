using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace CUERipper.AI;

public sealed class SettingsStore
{
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("CUERipper.AI/settings/v1");
    private readonly string _settingsDirectory;
    private readonly string _settingsPath;

    public SettingsStore(string? settingsDirectory = null)
    {
        _settingsDirectory = settingsDirectory ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "CUERipperAI");
        _settingsPath = Path.Combine(_settingsDirectory, "settings.json");
    }

    public AppSettings Load()
    {
        if (!File.Exists(_settingsPath)) return new AppSettings();
        try
        {
            return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(_settingsPath), JsonOptions())
                   ?? new AppSettings();
        }
        catch (JsonException)
        {
            return new AppSettings();
        }
    }

    public void Save(AppSettings settings)
    {
        Directory.CreateDirectory(_settingsDirectory);
        var temporary = _settingsPath + ".tmp";
        File.WriteAllText(temporary, JsonSerializer.Serialize(settings, JsonOptions()));
        File.Move(temporary, _settingsPath, true);
    }

    public void SetApiKey(AppSettings settings, string apiKey)
    {
        if (string.IsNullOrWhiteSpace(apiKey)) throw new ArgumentException("The API key cannot be blank.", nameof(apiKey));
        var clear = Encoding.UTF8.GetBytes(apiKey.Trim());
        var protectedBytes = ProtectedData.Protect(clear, Entropy, DataProtectionScope.CurrentUser);
        CryptographicOperations.ZeroMemory(clear);
        settings.ApiKeyCiphertext = Convert.ToBase64String(protectedBytes);
    }

    public string GetApiKey(AppSettings settings)
    {
        if (string.IsNullOrWhiteSpace(settings.ApiKeyCiphertext)) return string.Empty;
        try
        {
            var encrypted = Convert.FromBase64String(settings.ApiKeyCiphertext);
            var clear = ProtectedData.Unprotect(encrypted, Entropy, DataProtectionScope.CurrentUser);
            try { return Encoding.UTF8.GetString(clear); }
            finally { CryptographicOperations.ZeroMemory(clear); }
        }
        catch (CryptographicException)
        {
            return string.Empty;
        }
    }

    public static IReadOnlyList<string> Validate(AppSettings settings, bool requireNfs = true, bool requireAi = true)
    {
        var errors = new List<string>();
        if (requireAi)
        {
            if (string.IsNullOrWhiteSpace(settings.AiBaseUrl) ||
                !Uri.TryCreate(settings.AiBaseUrl, UriKind.Absolute, out var aiUri) ||
                (aiUri.Scheme != Uri.UriSchemeHttps && aiUri.Scheme != Uri.UriSchemeHttp))
                errors.Add("Enter a valid AI provider base URL.");
            if (string.IsNullOrWhiteSpace(settings.AiModel)) errors.Add("Enter an AI model name.");
            if (settings.AiTimeoutSeconds is < 10 or > 600) errors.Add("AI timeout must be between 10 and 600 seconds.");
        }

        if (requireNfs)
        {
            if (string.IsNullOrWhiteSpace(settings.NfsServer)) errors.Add("Enter the NFS server.");
            if (string.IsNullOrWhiteSpace(settings.NfsExportPath)) errors.Add("Enter the NFS export path.");
            if (string.IsNullOrWhiteSpace(settings.NfsMountPoint)) errors.Add("Enter a local NFS mount point or drive letter.");
        }
        return errors;
    }

    private static JsonSerializerOptions JsonOptions() => new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };
}
