using System.Diagnostics;

namespace CUERipper.AI;

public sealed class SettingsForm : Form
{
    private readonly SettingsStore _store;
    private readonly ComboBox _provider = new() { DropDownStyle = ComboBoxStyle.DropDownList };
    private readonly TextBox _baseUrl = new();
    private readonly TextBox _model = new();
    private readonly TextBox _apiKey = new() { UseSystemPasswordChar = true };
    private readonly NumericUpDown _timeout = new() { Minimum = 10, Maximum = 600 };
    private readonly TextBox _musicBrainz = new();
    private readonly TextBox _coverArt = new();
    private readonly TextBox _nfsServer = new();
    private readonly TextBox _nfsPath = new();
    private readonly TextBox _mountPoint = new();
    private readonly TextBox _mountOptions = new();
    private readonly TextBox _staging = new();
    private readonly CheckBox _mountWhenNeeded = new() { Text = "Mount the NFS export when it is not already mounted", AutoSize = true };
    private readonly CheckBox _keepLocal = new() { Text = "Keep the local ripped copy after a successful export", AutoSize = true };
    private readonly Label _status = new() { AutoSize = true, ForeColor = Color.DarkSlateBlue };
    private bool _hasSavedApiKey;

    public SettingsForm(SettingsStore? store = null)
    {
        _store = store ?? new SettingsStore();
        Text = "CUERipper AI — AI & NFS Settings";
        Width = 720;
        Height = 620;
        MinimumSize = new Size(640, 520);
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleMode = AutoScaleMode.Dpi;

        _provider.Items.AddRange(Enum.GetNames<AiProviderKind>());
        var tabs = new TabControl { Dock = DockStyle.Fill };
        tabs.TabPages.Add(BuildAiTab());
        tabs.TabPages.Add(BuildNfsTab());
        tabs.TabPages.Add(BuildMetadataTab());

        var save = new Button { Text = "Save", AutoSize = true };
        save.Click += (_, _) => SaveSettings();
        var cancel = new Button { Text = "Cancel", AutoSize = true, DialogResult = DialogResult.Cancel };
        var buttons = new FlowLayoutPanel
        {
            Dock = DockStyle.Bottom,
            Height = 54,
            FlowDirection = FlowDirection.RightToLeft,
            Padding = new Padding(10)
        };
        buttons.Controls.Add(cancel);
        buttons.Controls.Add(save);
        buttons.Controls.Add(_status);
        Controls.Add(tabs);
        Controls.Add(buttons);
        AcceptButton = save;
        CancelButton = cancel;
        Load += (_, _) => LoadSettings();
    }

    private TabPage BuildAiTab()
    {
        var page = new TabPage("AI provider");
        var table = NewTable();
        AddRow(table, "Provider", _provider,
            "Choose the protocol used by your provider. OpenAI-compatible supports local and hosted compatible endpoints.");
        AddRow(table, "Base URL", _baseUrl, "Enter the provider's API base URL. This value is not built into the app.");
        AddRow(table, "Vision model", _model, "Enter a model that accepts image input.");
        AddRow(table, "API key", _apiKey, "The key is encrypted for the current Windows user with DPAPI and is never shown again.");
        AddRow(table, "Timeout (seconds)", _timeout, null);
        page.Controls.Add(table);
        return page;
    }

    private TabPage BuildNfsTab()
    {
        var page = new TabPage("NFS export");
        var table = NewTable();
        AddRow(table, "NFS server", _nfsServer, "Host name or IP address entered by the user.");
        AddRow(table, "Export path", _nfsPath, "Server export path, for example /volume/music.");
        AddRow(table, "Windows mount point", _mountPoint, "A drive letter such as Z: or an existing absolute mount folder.");
        AddRow(table, "Mount options", _mountOptions, "Optional Windows NFS client options, such as anon or mtype=hard.");
        AddRow(table, "Local rip staging folder", _staging, "CUERipper writes locally first; the completed album is then copied transactionally to NFS.");
        AddWideRow(table, _mountWhenNeeded);
        AddWideRow(table, _keepLocal);
        var test = new Button { Text = "Test mount and write access", AutoSize = true };
        test.Click += async (_, _) => await TestNfsAsync(test);
        AddWideRow(table, test);
        page.Controls.Add(table);
        return page;
    }

    private TabPage BuildMetadataTab()
    {
        var page = new TabPage("Official metadata services");
        var table = NewTable();
        AddRow(table, "MusicBrainz API", _musicBrainz, "Used to verify the release, official label, date, and track names after AI image recognition.");
        AddRow(table, "Cover Art Archive", _coverArt, "Used to retrieve the official release cover when available.");
        page.Controls.Add(table);
        return page;
    }

    private void LoadSettings()
    {
        var settings = _store.Load();
        _provider.SelectedItem = settings.AiProvider.ToString();
        _baseUrl.Text = settings.AiBaseUrl;
        _model.Text = settings.AiModel;
        _timeout.Value = Math.Clamp(settings.AiTimeoutSeconds, (int)_timeout.Minimum, (int)_timeout.Maximum);
        _musicBrainz.Text = settings.MusicBrainzBaseUrl;
        _coverArt.Text = settings.CoverArtBaseUrl;
        _nfsServer.Text = settings.NfsServer;
        _nfsPath.Text = settings.NfsExportPath;
        _mountPoint.Text = settings.NfsMountPoint;
        _mountOptions.Text = settings.NfsMountOptions;
        _staging.Text = settings.LocalRipStagingPath;
        _mountWhenNeeded.Checked = settings.MountNfsWhenNeeded;
        _keepLocal.Checked = settings.KeepLocalCopy;
        _hasSavedApiKey = !string.IsNullOrWhiteSpace(_store.GetApiKey(settings));
        _apiKey.PlaceholderText = _hasSavedApiKey ? "Saved securely — enter a new value to replace" : "Enter API key";
    }

    private AppSettings ReadForm()
    {
        var settings = _store.Load();
        settings.AiProvider = Enum.TryParse<AiProviderKind>(_provider.SelectedItem?.ToString(), out var provider)
            ? provider : AiProviderKind.OpenAiCompatible;
        settings.AiBaseUrl = _baseUrl.Text.Trim();
        settings.AiModel = _model.Text.Trim();
        settings.AiTimeoutSeconds = (int)_timeout.Value;
        settings.MusicBrainzBaseUrl = _musicBrainz.Text.Trim();
        settings.CoverArtBaseUrl = _coverArt.Text.Trim();
        settings.NfsServer = _nfsServer.Text.Trim();
        settings.NfsExportPath = _nfsPath.Text.Trim();
        settings.NfsMountPoint = _mountPoint.Text.Trim();
        settings.NfsMountOptions = _mountOptions.Text.Trim();
        settings.LocalRipStagingPath = _staging.Text.Trim();
        settings.MountNfsWhenNeeded = _mountWhenNeeded.Checked;
        settings.KeepLocalCopy = _keepLocal.Checked;
        if (!string.IsNullOrWhiteSpace(_apiKey.Text)) _store.SetApiKey(settings, _apiKey.Text);
        return settings;
    }

    private void SaveSettings()
    {
        var settings = ReadForm();
        _store.Save(settings);
        _apiKey.Clear();
        _hasSavedApiKey = !string.IsNullOrWhiteSpace(_store.GetApiKey(settings));
        _apiKey.PlaceholderText = _hasSavedApiKey ? "Saved securely — enter a new value to replace" : "Enter API key";
        _status.Text = "Settings saved.";
        DialogResult = DialogResult.OK;
        Close();
    }

    private async Task TestNfsAsync(Button button)
    {
        button.Enabled = false;
        try
        {
            var settings = ReadForm();
            _store.Save(settings);
            var errors = SettingsStore.Validate(settings, requireNfs: true, requireAi: false);
            if (errors.Count > 0) throw new InvalidOperationException(string.Join(Environment.NewLine, errors));
            var progress = new Progress<string>(message => _status.Text = message);
            var root = await new NfsExporter(_store).EnsureMountedAsync(settings, progress, CancellationToken.None);
            var probe = Path.Combine(root, ".cueripper-ai-settings-test-" + Guid.NewGuid().ToString("N"));
            await File.WriteAllTextAsync(probe, "ok");
            File.Delete(probe);
            MessageBox.Show(this, "The NFS mount is available and writable.", "NFS test", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, ex.Message, "NFS test failed", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally { button.Enabled = true; }
    }

    private static TableLayoutPanel NewTable() => new()
    {
        Dock = DockStyle.Fill,
        AutoScroll = true,
        Padding = new Padding(16),
        ColumnCount = 2,
        RowCount = 0,
        AutoSize = true
    };

    private static void AddRow(TableLayoutPanel table, string label, Control control, string? help)
    {
        var row = table.RowCount++;
        table.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        table.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left, Margin = new Padding(3, 8, 12, 3) }, 0, row);
        var panel = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, Dock = DockStyle.Fill, WrapContents = false };
        control.Width = 430;
        panel.Controls.Add(control);
        if (!string.IsNullOrWhiteSpace(help)) panel.Controls.Add(new Label { Text = help, AutoSize = true, ForeColor = Color.DimGray, MaximumSize = new Size(500, 0) });
        table.Controls.Add(panel, 1, row);
    }

    private static void AddWideRow(TableLayoutPanel table, Control control)
    {
        var row = table.RowCount++;
        table.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        table.Controls.Add(control, 0, row);
        table.SetColumnSpan(control, 2);
    }
}
