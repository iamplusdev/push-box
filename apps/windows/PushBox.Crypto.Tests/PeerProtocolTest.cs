using System.Text;
using System.Text.Json;
using PushBox.Windows.Crypto;
using PushBox.Windows.Net;
using PushBox.Windows.Peer;
using Xunit;

namespace PushBox.Crypto.Tests;

/// <summary>设备直传的握手 canonical 与 Android 逐字节一致；布尔必须是小写的 true/false。</summary>
public class PeerProtocolTest
{
    [Fact]
    public void DeviceMessageKindIsPayloadKindNotFrameType()
    {
        using var doc = JsonDocument.Parse(
            "{\"seq\":7,\"id\":\"dm_1\",\"from_device\":\"a\",\"to_device\":\"b\",\"kind\":\"file\"," +
            "\"file_name\":\"x.bin\",\"file_size\":42,\"file_status\":\"pending\",\"created_at\":1}");
        var frame = FrameParser.ReadDeviceMessage(doc.RootElement);
        Assert.True(frame.IsFile);
        Assert.Equal("dm", frame.Kind);
    }

    [Fact]
    public void HelloCanonicalHasNoTrailingNewline()
    {
        var nonce = new byte[] { 1, 2, 3 };
        var eph = new byte[] { 9, 8 };
        var text = Encoding.UTF8.GetString(
            PeerCanonical.Hello("dev-a", "dev-b", "dm_1", 123, nonce, eph, "报告 v2.pdf", 42, "ab", 0));
        Assert.Equal(
            "pushbox-peer-hello-v1\ndev-a\ndev-b\ndm_1\n123\n" + B64Url.Encode(nonce) + "\n"
            + B64Url.Encode(eph) + "\n报告 v2.pdf\n42\nab\n0", text);
    }

    [Fact]
    public void AcceptCanonicalUsesLowercaseBooleans()
    {
        var nonce = new byte[] { 1 };
        var eph = new byte[] { 2 };
        var complete = Encoding.UTF8.GetString(
            PeerCanonical.Accept("dev-a", "dev-b", "dm_1", 9, nonce, eph, 42, "ab", true));
        var partial = Encoding.UTF8.GetString(
            PeerCanonical.Accept("dev-a", "dev-b", "dm_1", 9, nonce, eph, 40, "ab", false));
        Assert.EndsWith("\n42\nab\ntrue", complete);
        Assert.EndsWith("\n40\nab\nfalse", partial);
    }

    [Fact]
    public void FileNameIsReducedToSafeBaseName()
    {
        Assert.Equal("a b_.txt", PeerAddresses.SanitizeFileName("../../a b?.txt"));
        Assert.Equal("file", PeerAddresses.SanitizeFileName("..."));
    }
}
