using System;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using PushBox.Windows.Data;

namespace PushBox.Windows.Net;

/// <summary>一次选路结果：<see cref="BaseUrl"/> 是本轮所有请求的根地址。</summary>
public sealed record ServerEndpoint(string BaseUrl, bool IsIpv6);

/// <summary>
/// 双入口选路：本机有 IPv6 且直连入口探活成功时优先走 IPv6，否则回落到 EdgeOne IPv4。
/// 探活结果按短 TTL 缓存；运行中 IPv6 请求失败会立即标记不可用并退避重探，网络变化时清缓存重新判断。
/// </summary>
public sealed class EndpointSelector
{
    public const string PingPath = "/api/v1/ping";
    private static readonly TimeSpan DefaultProbeTimeout = TimeSpan.FromMilliseconds(1200);
    private static readonly TimeSpan DefaultPositiveTtl = TimeSpan.FromMinutes(5);
    private static readonly TimeSpan DefaultNegativeTtl = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan MaxNegativeTtl = TimeSpan.FromMinutes(5);

    private readonly HttpClient _http;
    private readonly Func<bool> _ipv6Available;
    private readonly Func<long> _clockMs;
    private readonly TimeSpan _probeTimeout;
    private readonly TimeSpan _positiveTtl;
    private readonly TimeSpan _negativeTtl;
    private readonly object _gate = new();

    private string? _cachedFor;
    private bool _cachedOk;
    private long _expiresAtMs;
    private int _failures;

    public EndpointSelector(HttpClient? http = null, Func<bool>? ipv6Available = null,
        Func<long>? clockMs = null, TimeSpan? probeTimeout = null,
        TimeSpan? positiveTtl = null, TimeSpan? negativeTtl = null)
    {
        _http = http ?? new HttpClient();
        _ipv6Available = ipv6Available ?? HasLocalIpv6;
        _clockMs = clockMs ?? (() => Environment.TickCount64);
        _probeTimeout = probeTimeout ?? DefaultProbeTimeout;
        _positiveTtl = positiveTtl ?? DefaultPositiveTtl;
        _negativeTtl = negativeTtl ?? DefaultNegativeTtl;
    }

    /// <summary>本机是否存在可用的非环回、非链路本地 IPv6 地址（链路本地地址不能访问公网源站）。</summary>
    public static bool HasLocalIpv6()
    {
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up
                    || nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in nic.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetworkV6) continue;
                    if (IPAddress.IsLoopback(ua.Address) || ua.Address.IsIPv6LinkLocal
                        || ua.Address.IsIPv6Multicast || ua.Address.IsIPv6SiteLocal) continue;
                    return true;
                }
            }
        }
        catch (NetworkInformationException)
        {
        }
        return false;
    }

    public async Task<ServerEndpoint> ResolveAsync(DeviceIdentity identity, CancellationToken ct = default)
    {
        var edge = new ServerEndpoint(identity.ServerBaseUrl, false);
        var ipv6 = (identity.Ipv6BaseUrl ?? "").Trim();
        if (ipv6.Length == 0 || !_ipv6Available()) return edge;

        var now = _clockMs();
        lock (_gate)
        {
            if (_cachedFor == ipv6 && now < _expiresAtMs)
                return _cachedOk ? new ServerEndpoint(ipv6, true) : edge;
        }

        var ok = await ProbeAsync(ipv6, ct).ConfigureAwait(false);
        lock (_gate)
        {
            RecordLocked(ipv6, ok, now);
        }
        return ok ? new ServerEndpoint(ipv6, true) : edge;
    }

    /// <summary>运行中 IPv6 入口传输失败：立即标记不可用，并在退避窗口内直接回落 EdgeOne。</summary>
    public void MarkFailed(string? ipv6BaseUrl)
    {
        var ipv6 = (ipv6BaseUrl ?? "").Trim();
        if (ipv6.Length == 0) return;
        lock (_gate) RecordLocked(ipv6, false, _clockMs());
    }

    /// <summary>网络变化或用户改了地址：丢掉结论，下次请求重新探测。</summary>
    public void Invalidate()
    {
        lock (_gate)
        {
            _cachedFor = null;
            _expiresAtMs = 0;
            _failures = 0;
        }
    }

    private void RecordLocked(string ipv6, bool ok, long now)
    {
        if (_cachedFor != ipv6) _failures = 0;
        _cachedFor = ipv6;
        _cachedOk = ok;
        if (ok)
        {
            _failures = 0;
            _expiresAtMs = now + (long)_positiveTtl.TotalMilliseconds;
            return;
        }

        _failures = Math.Min(_failures + 1, 5);
        var ttlMs = _negativeTtl.TotalMilliseconds * Math.Pow(2, _failures - 1);
        _expiresAtMs = now + (long)Math.Min(ttlMs, MaxNegativeTtl.TotalMilliseconds);
    }

    private async Task<bool> ProbeAsync(string ipv6BaseUrl, CancellationToken ct)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(_probeTimeout);
        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Get,
                DeviceClient.BuildUrl(ipv6BaseUrl, PingPath));
            using var response = await _http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead,
                timeout.Token).ConfigureAwait(false);
            if (response.StatusCode != HttpStatusCode.OK) return false;
            var text = await response.Content.ReadAsStringAsync(timeout.Token).ConfigureAwait(false);
            if (text.Length == 0 || text.Length > 512) return false;
            using var doc = JsonDocument.Parse(text);
            var root = doc.RootElement;
            return root.ValueKind == JsonValueKind.Object
                && root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.True
                && root.TryGetProperty("service", out var service)
                && service.ValueKind == JsonValueKind.String
                && service.GetString() == "pushbox";
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested)
        {
            throw;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch (HttpRequestException)
        {
            return false;
        }
        catch (IOException)
        {
            return false;
        }
        catch (JsonException)
        {
            return false;
        }
    }
}
