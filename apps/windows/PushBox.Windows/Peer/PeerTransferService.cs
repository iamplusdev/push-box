using System;
using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using PushBox.Windows.Crypto;
using PushBox.Windows.Data;
using PushBox.Windows.Net;

namespace PushBox.Windows.Peer;

/// <summary>一次直传的进度；窗口按 MsgId 覆盖同一条消息的状态即可。</summary>
public sealed record PeerTransferState(string MsgId, string PeerId, string FileName, long Total,
    long Done, string Status, string? Error = null, string? Host = null);

/// <summary>
/// 设备间直传（局域网 / 原生 IPv6）。服务端只做目录，从不下发文件字节。
/// 握手是带签名的明文 JSON，双方身份用设备列表里的公钥校验；之后两个方向各派生一把
/// AES-256-GCM 密钥，帧序号当 nonce/AAD。canonical 与 Android 的 PeerCanonical 逐字节一致。
/// </summary>
public sealed class PeerTransferService : IDisposable
{
    private const string Magic = "PBD1";
    private const int ChunkBytes = 512 * 1024;
    private const int MaxHandshakeBytes = 16 * 1024;
    private const int MaxAckBytes = 4 * 1024;
    private static readonly TimeSpan ConnectTimeout = TimeSpan.FromSeconds(5);
    private static readonly TimeSpan HandshakeTimeout = TimeSpan.FromSeconds(15);
    private static readonly TimeSpan DataTimeout = TimeSpan.FromSeconds(60);
    private const long ClockSkewMillis = 300_000L;
    private static readonly byte[] C2SInfo = Encoding.UTF8.GetBytes("pushbox-peer-c2s-v1");
    private static readonly byte[] S2CInfo = Encoding.UTF8.GetBytes("pushbox-peer-s2c-v1");

    private readonly DeviceClient _client;
    private readonly IdentityStore _identities;
    private readonly CancellationTokenSource _stop = new();
    private readonly ConcurrentDictionary<string, PeerTransferState> _states = new();
    private readonly ConcurrentDictionary<string, string> _received = new();
    private TcpListener? _listener;
    private Task? _loop;

    public PeerTransferService(DeviceClient client, IdentityStore identities)
    {
        _client = client;
        _identities = identities;
    }

    public int Port { get; private set; }

    public static string DirectoryPath => Path.Combine(IdentityStore.DefaultDirectory, "peer");

    /// <summary>传输状态变化（任意线程）。</summary>
    public event Action<PeerTransferState>? TransferChanged;

    /// <summary>收到并校验完成的文件：消息 id + 本地路径。</summary>
    public event Action<string, string>? FileReceived;

    public PeerTransferState? StateOf(string msgId) =>
        _states.TryGetValue(msgId, out var state) ? state : null;

    public string? ReceivedPath(string msgId) =>
        _received.TryGetValue(msgId, out var path) ? path : null;

    /// <summary>重启后内存表是空的：按消息 id + 文件名回到落盘目录找那份已完成的文件。</summary>
    public string? FindReceivedPath(string msgId, string? fileName)
    {
        if (string.IsNullOrEmpty(fileName)) return null;
        var target = Path.Combine(DirectoryPath,
            msgId + "_" + PeerAddresses.SanitizeFileName(fileName));
        return File.Exists(target) ? target : null;
    }

    public void Start()
    {
        if (_listener != null) return;
        TcpListener listener;
        try
        {
            listener = new TcpListener(IPAddress.IPv6Any, 0);
            listener.Server.DualMode = true;
            listener.Start();
        }
        catch (SocketException)
        {
            // 关掉 IPv6 的机器上 IPv6Any 绑不起来：退到 IPv4 监听，局域网照常可用
            listener = new TcpListener(IPAddress.Any, 0);
            listener.Start();
        }

        _listener = listener;
        Port = ((IPEndPoint)listener.LocalEndpoint).Port;
        System.IO.Directory.CreateDirectory(DirectoryPath);
        _loop = Task.Run(() => AcceptLoopAsync(listener, _stop.Token));
    }

    /// <summary>把监听端口与本机地址登记到服务端，供同 Space 设备取用。</summary>
    public async Task RegisterAsync(DeviceIdentity identity, CancellationToken ct = default)
    {
        if (Port == 0) return;
        var hosts = PeerAddresses.LocalHosts();
        if (hosts.Count == 0) return;
        await _client.RegisterDirectAsync(identity, Port, hosts, ct).ConfigureAwait(false);
    }

    /// <summary>发送端入口：查对端公钥/地址，逐条试到通；失败回报 file-status=failed。</summary>
    public async Task SendAsync(DeviceIdentity identity, string peerId, DeviceMessageFrame message,
        string filePath, string mime, CancellationToken ct = default)
    {
        var total = new FileInfo(filePath).Length;
        SetState(new PeerTransferState(message.Id, peerId, message.FileName ?? Path.GetFileName(filePath),
            total, 0, "connecting"));
        try
        {
            var peers = await _client.DevicesAsync(identity, ct).ConfigureAwait(false);
            var peer = peers.FirstOrDefault(d => d.DeviceId == peerId)
                       ?? throw new InvalidOperationException("对方设备不在空间内");
            var endpoint = peer.Direct ?? throw new InvalidOperationException("对方未开直连（可能不在线）");
            if (peer.SignPubkey == null || peer.EncPubkey == null)
                throw new InvalidOperationException("缺少对方公钥");
            var signPub = B64Url.Decode(peer.SignPubkey);
            var hosts = endpoint.LanHosts.Concat(endpoint.GlobalHosts).ToList();
            if (hosts.Count == 0) throw new InvalidOperationException("对方没有可用直连地址");

            Exception? last = null;
            foreach (var host in hosts)
            {
                try
                {
                    await TransferAsync(identity, peerId, message, filePath, mime, host,
                        endpoint.Port, signPub, ct).ConfigureAwait(false);
                    return;
                }
                catch (Exception e) when (e is not OperationCanceledException)
                {
                    last = e;
                }
            }

            throw last ?? new InvalidOperationException("直连失败");
        }
        catch (Exception e)
        {
            SetState(new PeerTransferState(message.Id, peerId, message.FileName ?? "", total, 0,
                "failed", e.Message));
            try
            {
                await _client.UpdateDeviceFileStatusAsync(identity, peerId, message.Id, "failed", ct)
                    .ConfigureAwait(false);
            }
            catch
            {
                // 状态回写失败不该盖掉原本的传输失败
            }
        }
    }

    private async Task TransferAsync(DeviceIdentity identity, string peerId, DeviceMessageFrame message,
        string filePath, string mime, string host, int port, byte[] peerSignPub, CancellationToken ct)
    {
        var msgId = message.Id;
        var info = new FileInfo(filePath);
        var sha = string.IsNullOrWhiteSpace(message.FileSha256)
            ? await Sha256Async(filePath, ct).ConfigureAwait(false)
            : message.FileSha256!;
        var ephPriv = RandomNumberGenerator.GetBytes(32);
        var ephPub = X25519Kex.DerivePublic(ephPriv);
        var nonce = RandomNumberGenerator.GetBytes(16);
        var ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var name = message.FileName ?? info.Name;

        using var socket = new Socket(SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
        using (var connect = CancellationTokenSource.CreateLinkedTokenSource(ct))
        {
            connect.CancelAfter(ConnectTimeout);
            await socket.ConnectAsync(host, port, connect.Token).ConfigureAwait(false);
        }

        socket.ReceiveTimeout = (int)HandshakeTimeout.TotalMilliseconds;
        using var stream = new NetworkStream(socket, ownsSocket: false);
        var hello = new Dictionary<string, object?>
        {
            ["magic"] = Magic,
            ["v"] = 1,
            ["msg_id"] = msgId,
            ["from"] = identity.DeviceId,
            ["to"] = peerId,
            ["ts"] = ts,
            ["nonce"] = B64Url.Encode(nonce),
            ["eph_pub"] = B64Url.Encode(ephPub),
            ["file"] = new Dictionary<string, object?>
            {
                ["name"] = name, ["size"] = info.Length, ["mime"] = mime, ["sha256"] = sha
            },
            ["sig"] = B64Url.Encode(Ed25519Sign.Sign(identity.SignPrivSeed,
                PeerCanonical.Hello(identity.DeviceId, peerId, msgId, ts, nonce, ephPub, name,
                    info.Length, sha, 0)))
        };
        await WriteFrameAsync(stream, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(hello)), ct)
            .ConfigureAwait(false);

        var acceptRaw = await ReadFrameAsync(stream, MaxHandshakeBytes, ct).ConfigureAwait(false);
        using var accept = JsonDocument.Parse(acceptRaw);
        var reply = accept.RootElement;
        if (!Bool(reply, "ok")) throw new InvalidOperationException(Str(reply, "error") ?? "对方拒绝直连");
        if (Str(reply, "magic") != Magic || Num(reply, "v") != 1)
            throw new InvalidOperationException("直连协议版本不一致");
        var replyTs = Num(reply, "ts");
        if (Math.Abs(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - replyTs) > ClockSkewMillis)
            throw new InvalidOperationException("对方时钟偏差过大");
        var replyNonce = B64Url.Decode(Str(reply, "nonce") ?? "");
        var replyEph = B64Url.Decode(Str(reply, "eph_pub") ?? "");
        var offset = Num(reply, "offset");
        if (offset < 0 || offset > info.Length) throw new InvalidOperationException("对方续传偏移非法");
        var complete = Bool(reply, "complete");
        var signed = PeerCanonical.Accept(identity.DeviceId, peerId, msgId, replyTs, replyNonce,
            replyEph, offset, sha, complete);
        var signature = B64Url.Decode(Str(reply, "sig") ?? "");
        if (!Ed25519Sign.Verify(peerSignPub, signed, signature))
            throw new InvalidOperationException("对方身份签名无效");
        if (complete)
        {
            SetState(new PeerTransferState(msgId, peerId, name, info.Length, info.Length, "sent", Host: host));
            await _client.UpdateDeviceFileStatusAsync(identity, peerId, msgId, "sent", ct)
                .ConfigureAwait(false);
            return;
        }

        var shared = X25519Kex.Agree(ephPriv, replyEph);
        var c2s = HkdfSha256.Derive(shared, nonce, C2SInfo, 32);
        var s2c = HkdfSha256.Derive(shared, nonce, S2CInfo, 32);
        socket.ReceiveTimeout = (int)DataTimeout.TotalMilliseconds;
        socket.SendTimeout = (int)DataTimeout.TotalMilliseconds;

        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var buffer = new byte[ChunkBytes];
        long sent = offset;
        using (var file = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read))
        {
            var left = offset;
            while (left > 0)
            {
                var n = await file.ReadAsync(buffer.AsMemory(0, (int)Math.Min(buffer.Length, left)), ct)
                    .ConfigureAwait(false);
                if (n <= 0) break;
                hash.AppendData(buffer, 0, n);
                left -= n;
            }

            file.Position = offset;
            long index = offset / ChunkBytes;
            SetState(new PeerTransferState(msgId, peerId, name, info.Length, sent, "sending", Host: host));
            while (true)
            {
                var n = await file.ReadAsync(buffer, ct).ConfigureAwait(false);
                if (n <= 0) break;
                hash.AppendData(buffer, 0, n);
                var sealedBytes = AesGcmCipher.Encrypt(c2s, index, buffer.AsSpan(0, n).ToArray());
                await WriteFrameAsync(stream, sealedBytes, ct).ConfigureAwait(false);
                index++;
                sent += n;
                SetState(new PeerTransferState(msgId, peerId, name, info.Length, sent, "sending", Host: host));
            }
        }

        await WriteFrameAsync(stream, Array.Empty<byte>(), ct).ConfigureAwait(false);
        var ackRaw = await ReadFrameAsync(stream, MaxAckBytes, ct).ConfigureAwait(false);
        using var ack = JsonDocument.Parse(AesGcmCipher.Decrypt(s2c, 0, ackRaw));
        if (!Bool(ack.RootElement, "ok"))
            throw new InvalidOperationException(Str(ack.RootElement, "error") ?? "对方校验失败");
        if (!string.Equals(Convert.ToHexString(hash.GetHashAndReset()).ToLowerInvariant(),
                sha.ToLowerInvariant(), StringComparison.Ordinal))
            throw new InvalidOperationException("发送端文件哈希在传输中变化");

        SetState(new PeerTransferState(msgId, peerId, name, info.Length, info.Length, "sent", Host: host));
        await _client.UpdateDeviceFileStatusAsync(identity, peerId, msgId, "sent", ct)
            .ConfigureAwait(false);
    }

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient client;
            try
            {
                client = await listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return;
            }
            catch
            {
                continue;
            }

            _ = Task.Run(() => ReceiveAsync(client, ct), ct);
        }
    }

    private async Task ReceiveAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            try
            {
                client.ReceiveTimeout = (int)HandshakeTimeout.TotalMilliseconds;
                var stream = client.GetStream();
                var helloRaw = await ReadFrameAsync(stream, MaxHandshakeBytes, ct).ConfigureAwait(false);
                using var hello = JsonDocument.Parse(helloRaw);
                var root = hello.RootElement;
                if (Str(root, "magic") != Magic || Num(root, "v") != 1) return;

                var identity = _identities.Load();
                var from = Str(root, "from") ?? "";
                var to = Str(root, "to") ?? "";
                var msgId = Str(root, "msg_id") ?? "";
                if (to != identity.DeviceId || from.Length == 0 || msgId.Length == 0) return;
                var ts = Num(root, "ts");
                if (Math.Abs(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - ts) > ClockSkewMillis)
                    return;

                var peers = await _client.DevicesAsync(identity, ct).ConfigureAwait(false);
                var peer = peers.FirstOrDefault(d => d.DeviceId == from);
                if (peer?.SignPubkey == null) return;
                var peerSign = B64Url.Decode(peer.SignPubkey);
                var nonce = B64Url.Decode(Str(root, "nonce") ?? "");
                var ephPub = B64Url.Decode(Str(root, "eph_pub") ?? "");
                var file = root.TryGetProperty("file", out var f) ? f : default;
                var name = Str(file, "name") ?? "";
                var size = Num(file, "size", -1);
                var sha = Str(file, "sha256") ?? "";
                if (name.Length == 0 || size < 0 || sha.Length != 64) return;
                var signed = PeerCanonical.Hello(from, to, msgId, ts, nonce, ephPub, name, size, sha, 0);
                if (!Ed25519Sign.Verify(peerSign, signed, B64Url.Decode(Str(root, "sig") ?? "")))
                    return;

                System.IO.Directory.CreateDirectory(DirectoryPath);
                var safe = PeerAddresses.SanitizeFileName(name);
                var target = Path.Combine(DirectoryPath, msgId + "_" + safe);
                var part = target + ".part";
                if (!File.Exists(part)) await File.WriteAllBytesAsync(part, Array.Empty<byte>(), ct)
                    .ConfigureAwait(false);
                var partInfo = new FileInfo(part);
                if (partInfo.Length > size) File.WriteAllBytes(part, Array.Empty<byte>());
                var offset = File.Exists(target) && new FileInfo(target).Length == size
                             && await Sha256Async(target, ct).ConfigureAwait(false) == sha
                    ? size
                    : new FileInfo(part).Length;

                var ephPriv = RandomNumberGenerator.GetBytes(32);
                var ephPubReply = X25519Kex.DerivePublic(ephPriv);
                var replyNonce = RandomNumberGenerator.GetBytes(16);
                var replyTs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                var complete = offset == size;
                var reply = new Dictionary<string, object?>
                {
                    ["magic"] = Magic,
                    ["v"] = 1,
                    ["ok"] = true,
                    ["device_id"] = identity.DeviceId,
                    ["ts"] = replyTs,
                    ["nonce"] = B64Url.Encode(replyNonce),
                    ["eph_pub"] = B64Url.Encode(ephPubReply),
                    ["offset"] = offset,
                    ["complete"] = complete,
                    ["sig"] = B64Url.Encode(Ed25519Sign.Sign(identity.SignPrivSeed,
                        PeerCanonical.Accept(from, to, msgId, replyTs, replyNonce, ephPubReply, offset,
                            sha, complete)))
                };
                await WriteFrameAsync(stream, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(reply)), ct)
                    .ConfigureAwait(false);
                if (complete)
                {
                    MarkReceived(msgId, target);
                    return;
                }

                var shared = X25519Kex.Agree(ephPriv, ephPub);
                var c2s = HkdfSha256.Derive(shared, nonce, C2SInfo, 32);
                var s2c = HkdfSha256.Derive(shared, nonce, S2CInfo, 32);
                client.ReceiveTimeout = (int)DataTimeout.TotalMilliseconds;

                using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
                await using (var partStream = new FileStream(part, FileMode.Open, FileAccess.ReadWrite,
                                 FileShare.None, 64 * 1024, useAsync: true))
                {
                    var left = offset;
                    var buf = new byte[ChunkBytes];
                    while (left > 0)
                    {
                        var n = await partStream.ReadAsync(buf.AsMemory(0, (int)Math.Min(buf.Length, left)), ct)
                            .ConfigureAwait(false);
                        if (n <= 0) break;
                        hash.AppendData(buf, 0, n);
                        left -= n;
                    }

                    partStream.Position = offset;
                    long index = offset / ChunkBytes;
                    SetState(new PeerTransferState(msgId, from, name, size, offset, "receiving"));
                    while (true)
                    {
                        var frame = await ReadFrameAsync(stream, ChunkBytes + 64, ct).ConfigureAwait(false);
                        if (frame.Length == 0) break;
                        var plain = AesGcmCipher.Decrypt(c2s, index, frame);
                        await partStream.WriteAsync(plain, ct).ConfigureAwait(false);
                        hash.AppendData(plain);
                        offset += plain.Length;
                        index++;
                        SetState(new PeerTransferState(msgId, from, name, size, offset, "receiving"));
                    }
                }

                var digest = Convert.ToHexString(hash.GetHashAndReset()).ToLowerInvariant();
                var ok = offset == size && digest == sha.ToLowerInvariant();
                if (ok)
                {
                    if (File.Exists(target)) File.Delete(target);
                    File.Move(part, target);
                    MarkReceived(msgId, target);
                }
                else
                {
                    if (digest != sha.ToLowerInvariant()) File.Delete(part);
                    SetState(new PeerTransferState(msgId, from, name, size, offset, "failed",
                        "文件校验失败"));
                }

                var ack = new Dictionary<string, object?>
                {
                    ["ok"] = ok,
                    ["error"] = ok ? null : offset != size ? "文件不完整" : "sha256 不匹配"
                };
                var ackJson = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(ack));
                await WriteFrameAsync(stream, AesGcmCipher.Encrypt(s2c, 0, ackJson), ct)
                    .ConfigureAwait(false);
            }
            catch (Exception e) when (e is IOException or SocketException or JsonException
                                          or CryptographicException or InvalidOperationException
                                          or OperationCanceledException)
            {
                // 对端中途放弃/网络断开：保留 .part 供下次续传，不弹给用户
            }
        }
    }

    private void MarkReceived(string msgId, string path)
    {
        _received[msgId] = path;
        var size = new FileInfo(path).Length;
        var state = _states.TryGetValue(msgId, out var prior)
            ? prior with { Done = size, Total = size, Status = "received", Error = null }
            : new PeerTransferState(msgId, "", Path.GetFileName(path), size, size, "received");
        SetState(state);
        FileReceived?.Invoke(msgId, path);
    }

    private void SetState(PeerTransferState state)
    {
        _states[state.MsgId] = state;
        TransferChanged?.Invoke(state);
    }

    private static async Task<string> Sha256Async(string path, CancellationToken ct)
    {
        await using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read,
            64 * 1024, useAsync: true);
        using var sha = SHA256.Create();
        var digest = await sha.ComputeHashAsync(stream, ct).ConfigureAwait(false);
        return Convert.ToHexString(digest).ToLowerInvariant();
    }

    private static async Task WriteFrameAsync(Stream stream, byte[] payload, CancellationToken ct)
    {
        var header = new byte[4];
        BinaryPrimitives.WriteInt32BigEndian(header, payload.Length);
        await stream.WriteAsync(header, ct).ConfigureAwait(false);
        if (payload.Length > 0) await stream.WriteAsync(payload, ct).ConfigureAwait(false);
        await stream.FlushAsync(ct).ConfigureAwait(false);
    }

    private static async Task<byte[]> ReadFrameAsync(Stream stream, int max, CancellationToken ct)
    {
        var header = new byte[4];
        await stream.ReadExactlyAsync(header, ct).ConfigureAwait(false);
        var len = BinaryPrimitives.ReadInt32BigEndian(header);
        if (len < 0 || len > max) throw new IOException($"frame too large: {len}");
        var payload = new byte[len];
        if (len > 0) await stream.ReadExactlyAsync(payload, ct).ConfigureAwait(false);
        return payload;
    }

    private static string? Str(JsonElement root, string name) =>
        root.TryGetProperty(name, out var el) && el.ValueKind == JsonValueKind.String
            ? el.GetString() : null;

    private static long Num(JsonElement root, string name, long fallback = 0) =>
        root.TryGetProperty(name, out var el) && el.ValueKind == JsonValueKind.Number
            ? el.GetInt64() : fallback;

    private static bool Bool(JsonElement root, string name) =>
        root.TryGetProperty(name, out var el)
        && (el.ValueKind == JsonValueKind.True
            || (el.ValueKind == JsonValueKind.Number && el.GetInt64() != 0));

    public void Dispose()
    {
        _stop.Cancel();
        try
        {
            _listener?.Stop();
        }
        catch
        {
            // 关闭监听本就允许失败
        }

        _listener = null;
        _stop.Dispose();
    }
}
