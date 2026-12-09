// Copy this file into the legacy .NET Framework CUERipper project.
// It deliberately has no dependency on the net8 CUERipper.AI executable.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace CUERipper
{
    internal static class AiSidecarBridge
    {
        internal sealed class Metadata
        {
            public string AlbumTitle { get; set; }
            public string AlbumArtist { get; set; }
            public string ReleaseDate { get; set; }
            public string Label { get; set; }
            public string CatalogNumber { get; set; }
            public string Barcode { get; set; }
            public string CoverArtPath { get; set; }
            public List<Track> Tracks { get; set; }
        }

        internal sealed class Track
        {
            public int Number { get; set; }
            public string Title { get; set; }
            public string Artist { get; set; }
        }

        private static string ExecutablePath
        {
            get { return Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "CUERipper.AI.exe"); }
        }

        private static string PendingPath
        {
            get
            {
                return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "CUERipperAI", "pending-metadata.json");
            }
        }

        internal static Metadata CaptureBeforeDiscInsertion(IWin32Window owner)
        {
            var exit = RunAndWait("--capture");
            if (exit == 10 || !File.Exists(PendingPath)) return null;
            if (exit != 0) throw new InvalidOperationException("CUERipper AI photo capture failed. Exit code: " + exit);
            return new JavaScriptSerializer().Deserialize<Metadata>(File.ReadAllText(PendingPath));
        }

        internal static void ShowSettings()
        {
            var exit = RunAndWait("--settings");
            if (exit != 0) throw new InvalidOperationException("CUERipper AI settings failed. Exit code: " + exit);
        }

        internal static Task ExportCompletedRipAsync(string completedAlbumDirectory)
        {
            if (string.IsNullOrWhiteSpace(completedAlbumDirectory))
                throw new ArgumentException("Completed album directory is required.", "completedAlbumDirectory");
            return Task.Run(() =>
            {
                var exit = RunAndWait("--export " + Quote(completedAlbumDirectory));
                if (exit != 0) throw new IOException("NFS export failed. Exit code: " + exit);
            });
        }

        internal static void ApplyOnlyMissing(object album, IEnumerable trackObjects, Metadata metadata, Action<string> coverSetter)
        {
            if (album == null || metadata == null) return;
            SetIfBlank(album, metadata.AlbumTitle, "Title", "AlbumTitle");
            SetIfBlank(album, metadata.AlbumArtist, "Artist", "AlbumArtist");
            SetIfBlank(album, metadata.ReleaseDate, "ReleaseDate", "Year", "Date");
            SetIfBlank(album, metadata.Label, "Label", "Publisher");
            SetIfBlank(album, metadata.CatalogNumber, "CatalogNumber", "Catalog");
            SetIfBlank(album, metadata.Barcode, "Barcode", "UPC", "EAN");

            var targets = trackObjects == null ? new List<object>() : trackObjects.Cast<object>().ToList();
            var tracks = metadata.Tracks ?? new List<Track>();
            for (var index = 0; index < Math.Min(targets.Count, tracks.Count); index++)
            {
                SetIfBlank(targets[index], tracks[index].Title, "Title", "TrackTitle");
                SetIfBlank(targets[index], First(tracks[index].Artist, metadata.AlbumArtist), "Artist", "TrackArtist");
            }
            if (!string.IsNullOrWhiteSpace(metadata.CoverArtPath) && File.Exists(metadata.CoverArtPath) && coverSetter != null)
                coverSetter(metadata.CoverArtPath);
        }

        private static int RunAndWait(string arguments)
        {
            if (!File.Exists(ExecutablePath)) throw new FileNotFoundException("CUERipper.AI.exe was not found next to CUERipper.exe.", ExecutablePath);
            var process = Process.Start(new ProcessStartInfo
            {
                FileName = ExecutablePath,
                Arguments = arguments,
                UseShellExecute = false,
                WorkingDirectory = AppDomain.CurrentDomain.BaseDirectory
            });
            if (process == null) throw new InvalidOperationException("Could not start CUERipper.AI.exe.");
            using (process) { process.WaitForExit(); return process.ExitCode; }
        }

        private static void SetIfBlank(object target, string proposed, params string[] candidates)
        {
            if (string.IsNullOrWhiteSpace(proposed)) return;
            foreach (var name in candidates)
            {
                var property = target.GetType().GetProperty(name, BindingFlags.Instance | BindingFlags.Public);
                if (property == null || !property.CanRead || !property.CanWrite) continue;
                var current = property.GetValue(target, null);
                if (current != null && !string.IsNullOrWhiteSpace(current.ToString())) return;
                if (property.PropertyType == typeof(string)) { property.SetValue(target, proposed, null); return; }
                int number;
                var year = proposed.Length >= 4 ? proposed.Substring(0, 4) : proposed;
                if (property.PropertyType == typeof(int) && int.TryParse(year, out number))
                { property.SetValue(target, number, null); return; }
            }
        }

        private static string First(params string[] values)
        {
            return values.FirstOrDefault(value => !string.IsNullOrWhiteSpace(value)) ?? string.Empty;
        }

        private static string Quote(string value) { return "\"" + value.Replace("\"", "\\\"") + "\""; }
    }
}
