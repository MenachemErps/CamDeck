namespace CUERipper.AI;

internal static class Program
{
    [STAThread]
    private static async Task<int> Main(string[] args)
    {
        ApplicationConfiguration.Initialize();
        try
        {
            var command = args.Length == 0 ? "--capture" : args[0].ToLowerInvariant();
            switch (command)
            {
                case "--settings":
                    using (var settings = new SettingsForm()) settings.ShowDialog();
                    return 0;
                case "--capture":
                    using (var capture = new PreInsertForm())
                        return capture.ShowDialog() == DialogResult.OK ? 0 : 10;
                case "--export":
                    if (args.Length != 2 || string.IsNullOrWhiteSpace(args[1])) return 64;
                    var metadata = PendingMetadataStore.Load();
                    if (metadata is null) throw new InvalidOperationException("No reviewed pending metadata is available for export.");
                    await WriteExportLogAsync("Export started: " + args[1]);
                    var progress = new Progress<string>(message => WriteExportLogAsync(message).GetAwaiter().GetResult());
                    var destination = await new NfsExporter().ExportAlbumAsync(args[1], metadata, progress);
                    await WriteExportLogAsync("Export completed: " + destination);
                    return 0;
                default:
                    return 64;
            }
        }
        catch (Exception ex)
        {
            await WriteExportLogAsync(ex.ToString());
            MessageBox.Show(ex.Message, "CUERipper AI", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }

    private static async Task WriteExportLogAsync(string message)
    {
        var directory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CUERipperAI");
        Directory.CreateDirectory(directory);
        var path = Path.Combine(directory, "last-operation.log");
        await File.AppendAllTextAsync(path, $"{DateTimeOffset.Now:O} {message}{Environment.NewLine}");
    }
}
