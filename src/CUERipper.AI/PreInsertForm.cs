using System.ComponentModel;
using System.Diagnostics;

namespace CUERipper.AI;

public sealed class PreInsertForm : Form
{
    private readonly SettingsStore _store;
    private readonly DiscMetadata? _discMetadata;
    private readonly PictureBox _preview = new() { SizeMode = PictureBoxSizeMode.Zoom, Dock = DockStyle.Fill, BorderStyle = BorderStyle.FixedSingle };
    private readonly Label _status = new() { AutoSize = true, ForeColor = Color.DarkSlateBlue };
    private readonly Button _analyze = new() { Text = "Analyze photo", AutoSize = true, Enabled = false };
    private readonly Button _use = new() { Text = "Use metadata and continue", AutoSize = true, Enabled = false };
    private readonly TextBox _artist = new();
    private readonly TextBox _album = new();
    private readonly TextBox _date = new();
    private readonly TextBox _label = new();
    private readonly TextBox _catalog = new();
    private readonly TextBox _barcode = new();
    private readonly DataGridView _tracks = new() { Dock = DockStyle.Fill, AutoGenerateColumns = false, AllowUserToAddRows = true };
    private readonly BindingList<TrackMetadata> _trackRows = new();
    private string _imagePath = string.Empty;
    private DiscMetadata? _result;

    public DiscMetadata? Result => _result;

    public PreInsertForm(DiscMetadata? discMetadata = null, SettingsStore? store = null)
    {
        _discMetadata = discMetadata;
        _store = store ?? new SettingsStore();
        Text = "CUERipper AI — Photograph the CD before inserting it";
        Width = 980;
        Height = 720;
        MinimumSize = new Size(820, 600);
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleMode = AutoScaleMode.Dpi;
        BuildUi();
    }

    private void BuildUi()
    {
        var instruction = new Label
        {
            Text = "Before inserting the CD, take a clear photo of the front cover (and choose it below). The photo is sent only to the AI provider configured in Settings. Review all results before use.",
            Dock = DockStyle.Top,
            AutoSize = true,
            MaximumSize = new Size(920, 0),
            Padding = new Padding(12),
            Font = new Font(Font, FontStyle.Bold)
        };
        var choose = new Button { Text = "Choose cover photo…", AutoSize = true };
        choose.Click += (_, _) => ChoosePhoto();
        var camera = new Button { Text = "Open Windows Camera", AutoSize = true };
        camera.Click += (_, _) => OpenCamera();
        var settings = new Button { Text = "AI & NFS Settings…", AutoSize = true };
        settings.Click += (_, _) => new SettingsForm(_store).ShowDialog(this);
        _analyze.Click += async (_, _) => await AnalyzeAsync();

        var imageButtons = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true };
        imageButtons.Controls.Add(camera);
        imageButtons.Controls.Add(choose);
        imageButtons.Controls.Add(_analyze);
        imageButtons.Controls.Add(settings);
        imageButtons.Controls.Add(_status);
        var left = new Panel { Dock = DockStyle.Fill, Padding = new Padding(12) };
        left.Controls.Add(_preview);
        left.Controls.Add(imageButtons);

        _tracks.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "#", DataPropertyName = nameof(TrackMetadata.Number), Width = 48 });
        _tracks.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "Track title", DataPropertyName = nameof(TrackMetadata.Title), AutoSizeMode = DataGridViewAutoSizeColumnMode.Fill });
        _tracks.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "Artist", DataPropertyName = nameof(TrackMetadata.Artist), Width = 180 });
        _tracks.DataSource = _trackRows;

        var fields = new TableLayoutPanel { Dock = DockStyle.Top, AutoSize = true, ColumnCount = 2, Padding = new Padding(8) };
        AddField(fields, "Artist", _artist);
        AddField(fields, "Album", _album);
        AddField(fields, "Release date", _date);
        AddField(fields, "Official label", _label);
        AddField(fields, "Catalog number", _catalog);
        AddField(fields, "Barcode", _barcode);
        var right = new Panel { Dock = DockStyle.Fill };
        right.Controls.Add(_tracks);
        right.Controls.Add(fields);

        var split = new SplitContainer { Dock = DockStyle.Fill, SplitterDistance = 360 };
        split.Panel1.Controls.Add(left);
        split.Panel2.Controls.Add(right);

        var cancel = new Button { Text = "Skip AI metadata", AutoSize = true, DialogResult = DialogResult.Cancel };
        _use.Click += (_, _) => AcceptMetadata();
        var footer = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 52, FlowDirection = FlowDirection.RightToLeft, Padding = new Padding(8) };
        footer.Controls.Add(_use);
        footer.Controls.Add(cancel);

        Controls.Add(split);
        Controls.Add(footer);
        Controls.Add(instruction);
        CancelButton = cancel;
    }

    private void ChoosePhoto()
    {
        using var dialog = new OpenFileDialog
        {
            Title = "Choose a CD cover photo",
            Filter = "Images|*.jpg;*.jpeg;*.png;*.webp;*.gif|All files|*.*",
            CheckFileExists = true
        };
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        _imagePath = dialog.FileName;
        using var image = Image.FromFile(_imagePath);
        _preview.Image?.Dispose();
        _preview.Image = new Bitmap(image);
        _analyze.Enabled = true;
        _status.Text = "Photo selected.";
    }

    private void OpenCamera()
    {
        try
        {
            Process.Start(new ProcessStartInfo("microsoft.windows.camera:") { UseShellExecute = true });
            MessageBox.Show(this, "After saving the photo in Camera, return here and choose the saved image.",
                "Camera opened", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Windows Camera could not be opened: " + ex.Message, "Camera", MessageBoxButtons.OK, MessageBoxIcon.Warning);
        }
    }

    private async Task AnalyzeAsync()
    {
        _analyze.Enabled = false;
        UseWaitCursor = true;
        try
        {
            var progress = new Progress<string>(message => _status.Text = message);
            _result = await new MetadataCoordinator(_store).AnalyzeAndEnrichAsync(_imagePath, _discMetadata, progress);
            Populate(_result);
            _use.Enabled = true;
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, ex.Message, "Metadata analysis failed", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            UseWaitCursor = false;
            _analyze.Enabled = true;
        }
    }

    private void Populate(DiscMetadata metadata)
    {
        _artist.Text = metadata.AlbumArtist;
        _album.Text = metadata.AlbumTitle;
        _date.Text = metadata.ReleaseDate;
        _label.Text = metadata.Label;
        _catalog.Text = metadata.CatalogNumber;
        _barcode.Text = metadata.Barcode;
        _trackRows.Clear();
        foreach (var track in metadata.Tracks) _trackRows.Add(track);
        if (metadata.Warnings.Count > 0)
            _status.Text = "Review warnings: " + string.Join("; ", metadata.Warnings);
    }

    private void AcceptMetadata()
    {
        _tracks.EndEdit();
        _result ??= new DiscMetadata();
        _result.AlbumArtist = _artist.Text.Trim();
        _result.AlbumTitle = _album.Text.Trim();
        _result.ReleaseDate = _date.Text.Trim();
        _result.Label = _label.Text.Trim();
        _result.CatalogNumber = _catalog.Text.Trim();
        _result.Barcode = _barcode.Text.Trim();
        _result.Tracks = _trackRows.Where(t => !string.IsNullOrWhiteSpace(t.Title)).ToList();
        PendingMetadataStore.Save(_result);
        DialogResult = DialogResult.OK;
        Close();
    }

    private static void AddField(TableLayoutPanel panel, string label, Control control)
    {
        var row = panel.RowCount++;
        panel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        panel.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left, Margin = new Padding(3, 7, 8, 3) }, 0, row);
        control.Dock = DockStyle.Fill;
        control.Width = 420;
        panel.Controls.Add(control, 1, row);
    }
}
