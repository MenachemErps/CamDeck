using Xunit;

namespace CUERipper.AI.Tests;

public sealed class MetadataTests
{
    [Fact]
    public void Merge_PrefersDiscThenOfficialThenAi()
    {
        var disc = new DiscMetadata
        {
            AlbumTitle = "Disc title",
            Tracks = new() { new TrackMetadata { Number = 1, Title = "" } }
        };
        var official = new DiscMetadata
        {
            AlbumTitle = "Official title",
            AlbumArtist = "Official artist",
            Label = "Official label",
            Tracks = new() { new TrackMetadata { Number = 1, Title = "Official track" } }
        };
        var ai = new DiscMetadata
        {
            AlbumTitle = "AI title",
            AlbumArtist = "AI artist",
            Label = "AI label",
            Tracks = new() { new TrackMetadata { Number = 1, Title = "AI track" } }
        };

        var merged = MetadataCoordinator.Merge(disc, official, ai);

        Assert.Equal("Disc title", merged.AlbumTitle);
        Assert.Equal("Official artist", merged.AlbumArtist);
        Assert.Equal("Official label", merged.Label);
        Assert.Equal("Official track", merged.Tracks[0].Title);
    }

    [Fact]
    public void Merge_UsesAiWhenOtherSourcesAreBlank()
    {
        var merged = MetadataCoordinator.Merge(new DiscMetadata(), null, new DiscMetadata
        {
            AlbumTitle = "Photographed album",
            AlbumArtist = "Photographed artist",
            Tracks = new() { new TrackMetadata { Number = 1, Title = "Visible track" } }
        });
        Assert.Equal("Photographed album", merged.AlbumTitle);
        Assert.Equal("Visible track", merged.Tracks.Single().Title);
    }

    [Theory]
    [InlineData("Kind of Blue", "kindofblue", 1.0)]
    [InlineData("Miles Davis", "Miles Davies", 0.8)]
    public void MusicBrainzSimilarity_IsReasonable(string left, string right, double minimum)
    {
        var similarity = MusicBrainzClient.Similarity(MusicBrainzClient.Normalize(left), MusicBrainzClient.Normalize(right));
        Assert.True(similarity >= minimum, $"Expected >= {minimum}, got {similarity}");
    }

    [Fact]
    public void ExtractJsonObject_RemovesMarkdownFence()
    {
        var value = JsonHelpers.ExtractJsonObject("```json\n{\"album_title\":\"A\"}\n```");
        Assert.Equal("{\"album_title\":\"A\"}", value);
    }

    [Fact]
    public void SafeName_RemovesWindowsPathCharacters()
    {
        var value = NfsExporter.SafeName("Artist: Album/One");
        Assert.DoesNotContain(':', value);
        Assert.DoesNotContain('/', value);
    }
}
