using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Threading.Tasks;
using PushBox.Windows.Data;
using PushBox.Windows.Net;
using PushBox.Windows.Sync;
using PushBox.Windows.Views;
using Xunit;

namespace PushBox.Crypto.Tests;

/// <summary>
/// 双入口选路：有可用 IPv6 且直连探活成功时优先直连，否则回落 EdgeOne；
/// 运行中 IPv6 传输失败立即回落并退避，设置页可后补/清空 IPv6 地址。
/// </summary>
public class Ipv6EndpointTest : IDisposable
{
    private const string EdgeUrl = "https://edge.test";
    private const string Ipv6Url = "https://v6.test";
    private const string PingOk = "{\"ok\":true,\"service\":\"pushbox\"}";

    private readonly string _dir = Path.Combine(Path.GetTempPath(),
        "pushbox-ipv6-test-" + Guid.NewGuid().ToString("N"));

    private static DeviceIdentity Identity(string? ipv6 = Ipv6Url) => new(
        "dev_7f3a",
        Support.Hex(Support.Str(Support.Vectors.GetProperty("inputs"), "device_enc_priv")),
        Support.Hex(Support.Str(Support.Vectors.GetProperty("inputs"), "device_sign_seed")),
        "pbk_1a2b3c4d5e6f", "grp_001", EdgeUrl, "e76604b23bcf585d", 0L, null, ipv6);

    private static FakeHandler Pinging(Func<RecordedRequest, HttpResponseMessage>? nonPing = null,
        string pingBody = PingOk) => new(request =>
        request.Path.EndsWith(EndpointSelector.PingPath, StringComparison.Ordinal)
            ? Support.Reply(HttpStatusCode.OK, pingBody)
            : nonPing != null
                ? nonPing(request)
                : Support.Reply(HttpStatusCode.OK, Support.SealRestResponse("[]")));

    [Fact]
    public async Task NoIpv6ConfiguredStaysOnEdgeWithoutProbing()
    {
        var handler = new FakeHandler(_ => throw new InvalidOperationException("不该发任何请求"));
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true);

        var endpoint = await selector.ResolveAsync(Identity(ipv6: null));

        Assert.False(endpoint.IsIpv6);
        Assert.Equal(EdgeUrl, endpoint.BaseUrl);
        Assert.Empty(handler.Requests);
    }

    [Fact]
    public async Task LocalIpv6MissingSkipsProbeAndStaysOnEdge()
    {
        var handler = new FakeHandler(_ => throw new InvalidOperationException("本机没有 IPv6 时不该探活"));
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => false);

        var endpoint = await selector.ResolveAsync(Identity());

        Assert.False(endpoint.IsIpv6);
        Assert.Equal(EdgeUrl, endpoint.BaseUrl);
        Assert.Empty(handler.Requests);
    }

    [Fact]
    public async Task ValidPingSelectsIpv6AndIsCachedUntilPositiveTtlExpires()
    {
        long now = 1_000_000;
        var handler = Pinging();
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true,
            clockMs: () => now);

        var first = await selector.ResolveAsync(Identity());
        Assert.True(first.IsIpv6);
        Assert.Equal(Ipv6Url, first.BaseUrl);
        var ping = Assert.Single(handler.Requests);
        Assert.Equal("GET", ping.Method);
        Assert.Equal(Ipv6Url, ping.Message.RequestUri!.GetLeftPart(UriPartial.Authority));
        Assert.Equal(EndpointSelector.PingPath, ping.Path);

        now += 5 * 60_000L - 1;
        Assert.True((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Single(handler.Requests);

        now += 1;
        Assert.True((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Equal(2, handler.Requests.Count);
    }

    [Theory]
    [InlineData("")]
    [InlineData("{\"ok\":false,\"service\":\"pushbox\"}")]
    [InlineData("{\"ok\":true,\"service\":\"other\"}")]
    [InlineData("<html>ok</html>")]
    public async Task UnrecognisedPingFallsBackToEdgeAndBacksOff(string pingBody)
    {
        long now = 0;
        var handler = Pinging(pingBody: pingBody);
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true,
            clockMs: () => now);

        var first = await selector.ResolveAsync(Identity());
        Assert.False(first.IsIpv6);
        Assert.Equal(EdgeUrl, first.BaseUrl);
        Assert.Single(handler.Requests);

        now += 30_000 - 1;
        Assert.False((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Single(handler.Requests);

        now += 1;
        Assert.False((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Equal(2, handler.Requests.Count);
    }

    [Fact]
    public async Task MarkFailedImmediatelyFallsBackAndSkipsProbeDuringBackoff()
    {
        long now = 500_000;
        var handler = Pinging();
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true,
            clockMs: () => now);

        Assert.True((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Single(handler.Requests);

        selector.MarkFailed(Ipv6Url);
        var afterFailure = await selector.ResolveAsync(Identity());
        Assert.False(afterFailure.IsIpv6);
        Assert.Equal(EdgeUrl, afterFailure.BaseUrl);
        Assert.Single(handler.Requests);

        now += 30_000;
        Assert.True((await selector.ResolveAsync(Identity())).IsIpv6);
        Assert.Equal(2, handler.Requests.Count);
    }

    [Fact]
    public async Task InvalidateForcesANewProbe()
    {
        var handler = Pinging();
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true);

        await selector.ResolveAsync(Identity());
        selector.Invalidate();
        await selector.ResolveAsync(Identity());

        Assert.Equal(2, handler.Requests.Count);
    }

    [Fact]
    public async Task SignedRequestsGoToIpv6WhenProbeSucceeds()
    {
        var handler = Pinging();
        var client = new DeviceClient(new HttpClient(handler),
            endpoints: new EndpointSelector(new HttpClient(handler), ipv6Available: () => true));

        await client.DevicesAsync(Identity());

        Assert.Equal(2, handler.Requests.Count);
        var request = handler.Requests[1];
        Assert.Equal(Ipv6Url, request.Message.RequestUri!.GetLeftPart(UriPartial.Authority));
        Assert.Equal(DeviceClient.DevicesPath, request.Path);
        Assert.True(request.HasHeader("Authorization"));
    }

    [Fact]
    public async Task TransportFailureOnIpv6RetriesOnceOnEdgeAndCachesTheFallback()
    {
        var handler = new FakeHandler(request =>
        {
            if (request.Path == EndpointSelector.PingPath)
                return Support.Reply(HttpStatusCode.OK, PingOk);
            if (request.Message.RequestUri!.Host == "v6.test")
                throw new HttpRequestException("refused");
            return Support.Reply(HttpStatusCode.OK, Support.SealRestResponse("[]"));
        });
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true);
        var client = new DeviceClient(new HttpClient(handler), endpoints: selector);

        var devices = await client.DevicesAsync(Identity());

        Assert.Empty(devices);
        Assert.Equal(3, handler.Requests.Count);
        Assert.Equal("v6.test", handler.Requests[1].Message.RequestUri!.Host);
        Assert.Equal("edge.test", handler.Requests[2].Message.RequestUri!.Host);
        Assert.Equal(DeviceClient.DevicesPath, handler.Requests[2].Path);

        await client.DevicesAsync(Identity());
        Assert.Equal(4, handler.Requests.Count);
        Assert.Equal("edge.test", handler.Requests[3].Message.RequestUri!.Host);
        Assert.Equal(1, handler.Requests.Count(r => r.Path == EndpointSelector.PingPath));
    }

    [Fact]
    public async Task HttpErrorFromIpv6IsNotRetriedOnEdge()
    {
        var handler = new FakeHandler(request =>
            request.Path == EndpointSelector.PingPath
                ? Support.Reply(HttpStatusCode.OK, PingOk)
                : Support.Reply(HttpStatusCode.Unauthorized, Support.ErrorBody("invalid_token")));
        var client = new DeviceClient(new HttpClient(handler),
            endpoints: new EndpointSelector(new HttpClient(handler), ipv6Available: () => true));

        var error = await Assert.ThrowsAsync<PushBoxApiException>(() => client.DevicesAsync(Identity()));

        Assert.Equal("invalid_token", error.Code);
        Assert.Equal(2, handler.Requests.Count);
        Assert.All(handler.Requests.Skip(1), r => Assert.Equal("v6.test", r.Message.RequestUri!.Host));
    }

    [Fact]
    public async Task WebSocketConnectUsesIpv6EndpointWhenProbeSucceeds()
    {
        var handler = Pinging();
        var selector = new EndpointSelector(new HttpClient(handler), ipv6Available: () => true);
        var transport = new FakePushTransport();
        var connection = new PushConnection(Identity(), transport, new QuietObserver(), endpoints: selector);

        await connection.RunAsync(default);

        Assert.NotNull(transport.ConnectedTo);
        Assert.Equal("v6.test", transport.ConnectedTo!.Host);
        Assert.Equal(EndpointSelector.PingPath, Assert.Single(handler.Requests).Path);
    }

    [Fact]
    public void IdentityStoreRoundTripsAndClearsIpv6Address()
    {
        var store = new IdentityStore(_dir);
        var id = IdentityStore.CreateNew(EdgeUrl) with { Ipv6BaseUrl = Ipv6Url };
        store.Save(id);
        Assert.Equal(Ipv6Url, new IdentityStore(_dir).Load().Ipv6BaseUrl);

        store.Save(id with { Ipv6BaseUrl = null });
        Assert.True(string.IsNullOrEmpty(new IdentityStore(_dir).Load().Ipv6BaseUrl));
        Assert.DoesNotContain("ipv6_base_url", File.ReadAllText(store.FilePath));
    }

    [Theory]
    [InlineData("  https://v6.test/  ", "https://v6.test")]
    [InlineData("https://v6.test/path/", "https://v6.test/path")]
    public void NormalizeIpv6UrlTrimsAndValidates(string raw, string expected)
    {
        Assert.Equal(expected, SettingsModel.NormalizeIpv6Url(raw, EdgeUrl));
    }

    [Fact]
    public void NormalizeIpv6UrlTreatsBlankAsClear()
    {
        Assert.Null(SettingsModel.NormalizeIpv6Url("   ", EdgeUrl));
        Assert.Null(SettingsModel.NormalizeIpv6Url(null, EdgeUrl));
    }

    [Theory]
    [InlineData("not a url")]
    [InlineData("ftp://v6.test")]
    [InlineData("https://v6.test?token=secret")]
    [InlineData("https://user:pass@v6.test")]
    [InlineData("https://edge.test/")]
    public void NormalizeIpv6UrlRejectsInvalidOrSameAsEdge(string raw)
    {
        Assert.Throws<ArgumentException>(() => SettingsModel.NormalizeIpv6Url(raw, EdgeUrl));
    }

    [Fact]
    public void SaveIpv6BaseUrlPersistsInvalidatesAndClears()
    {
        var store = new IdentityStore(_dir);
        store.Save(Identity(ipv6: null));
        var client = new DeviceClient(new HttpClient(new FakeHandler(_ =>
            Support.Reply(HttpStatusCode.OK, PingOk))));
        var model = new SettingsModel(client, store);

        var saved = model.SaveIpv6BaseUrl("  https://v6.test/ ");
        Assert.True(saved.Ok);
        Assert.Contains("已保存", saved.Value);
        Assert.Equal(Ipv6Url, model.Ipv6BaseUrl);
        Assert.Equal(Ipv6Url, new IdentityStore(_dir).Load().Ipv6BaseUrl);

        var bad = model.SaveIpv6BaseUrl("ftp://bad");
        Assert.False(bad.Ok);
        Assert.NotEqual(string.Empty, bad.Error);
        Assert.Equal(Ipv6Url, new IdentityStore(_dir).Load().Ipv6BaseUrl);

        var cleared = model.SaveIpv6BaseUrl("   ");
        Assert.True(cleared.Ok);
        Assert.Contains("已清空", cleared.Value);
        Assert.Equal(string.Empty, model.Ipv6BaseUrl);
        Assert.True(string.IsNullOrEmpty(new IdentityStore(_dir).Load().Ipv6BaseUrl));
    }

    private sealed class QuietObserver : IPushObserver
    {
        public Task OnFrameAsync(Frame frame, CancellationToken ct) => Task.CompletedTask;
        public void OnPinServerFingerprint(string fingerprint) { }
    }

    public void Dispose()
    {
        try
        {
            if (Directory.Exists(_dir)) Directory.Delete(_dir, true);
        }
        catch (IOException)
        {
        }
    }
}
