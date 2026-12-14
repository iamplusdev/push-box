using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using PushBox.Windows.Data;
using PushBox.Windows.Net;
using PushBox.Windows.Peer;

namespace PushBox.Windows.Views;

/// <summary>设备单聊窗口：文字走服务端落库同步，文件字节只走 <see cref="PeerTransferService"/> 的直连。</summary>
public partial class DeviceChatWindow : Window
{
    private readonly DeviceClient _client;
    private readonly IdentityStore _identities;
    private readonly PeerTransferService _peer;
    private readonly DeviceRow _peerRow;
    private readonly string _peerId;
    private readonly DeviceIdentity _identity;
    private readonly ObservableCollection<ChatLine> _lines = new();
    private readonly Dictionary<string, ChatLine> _byId = new(StringComparer.Ordinal);
    private readonly Dictionary<string, string> _receivedPaths = new(StringComparer.Ordinal);
    private bool _sending;

    public string PeerId => _peerId;

    public DeviceChatWindow(DeviceClient client, IdentityStore identities, PeerTransferService peer,
        DeviceRow peerRow, Window? owner)
    {
        _client = client;
        _identities = identities;
        _peer = peer;
        _peerRow = peerRow;
        _peerId = peerRow.DeviceId;
        _identity = identities.Load();
        InitializeComponent();
        Owner = owner;
        Title = "与 " + peerRow.Name + " 的对话";
        TitleText.Text = peerRow.Name;
        RefreshPresence();
        MessageList.ItemsSource = _lines;
        _peer.TransferChanged += OnTransferChanged;
        _peer.FileReceived += OnFileReceived;
        Closed += (_, _) =>
        {
            _peer.TransferChanged -= OnTransferChanged;
            _peer.FileReceived -= OnFileReceived;
        };
        _ = LoadAsync();
    }

    private void RefreshPresence()
    {
        PresenceText.Text = _peerRow.Revoked
            ? "已吊销"
            : _peerRow.Online
                ? (_peerRow.HasDirect ? $"在线 · {_peerRow.RouteText}可直传" : "在线（未开直传）")
                : "离线 · 文件需等对方上线";
    }

    public async Task LoadAsync()
    {
        try
        {
            var page = await _client.DeviceMessagesAsync(_identity, _peerId).ConfigureAwait(false);
            foreach (var message in page.Messages)
            {
                var frame = message;
                await Dispatcher.InvokeAsync(() => Merge(frame));
            }

            await Dispatcher.InvokeAsync(ScrollToEnd);
        }
        catch (Exception e)
        {
            await Dispatcher.InvokeAsync(() => Notice.Text = "历史加载失败：" + Outcome<string>.Describe(e));
        }
    }

    /// <summary>长连接推来的一条 dm；历史里已有的同 id 消息只更新状态。</summary>
    public void HandleMessage(DeviceMessageFrame frame)
    {
        if (frame.FromDevice != _peerId && frame.ToDevice != _peerId) return;
        Dispatcher.BeginInvoke(() => Merge(frame));
    }

    private void Merge(DeviceMessageFrame frame)
    {
        if (_byId.TryGetValue(frame.Id, out var existing))
        {
            existing.SetServerStatus(frame.FileStatus, frame.IsFile);
            if (_receivedPaths.TryGetValue(frame.Id, out var received))
                existing.MarkPath(received, "已收到");
            else if (frame.IsFile && !existing.Mine
                     && _peer.FindReceivedPath(frame.Id, frame.FileName) is { } found)
                existing.MarkPath(found, "已收到");
            return;
        }

        var mine = frame.FromDevice == _identity.DeviceId;
        var line = new ChatLine(frame.Id, mine, frame.IsFile, frame.Body ?? "", frame.FileName ?? "",
            frame.IsFile ? FormatBytes(frame.FileSize) : "", frame.CreatedAt, frame.FileStatus);
        _byId[frame.Id] = line;
        _lines.Add(line);
        if (_receivedPaths.TryGetValue(frame.Id, out var path)) line.MarkPath(path, "已收到");
        else if (frame.IsFile && !mine)
        {
            var local = _peer.ReceivedPath(frame.Id) ?? _peer.FindReceivedPath(frame.Id, frame.FileName);
            if (local != null) line.MarkPath(local, "已收到");
        }

        var state = _peer.StateOf(frame.Id);
        if (state != null) ApplyTransfer(line, state);
        ScrollToEnd();
    }

    private void ScrollToEnd()
    {
        if (_lines.Count == 0) return;
        MessageList.UpdateLayout();
        MessageScroll.ScrollToEnd();
    }

    private async void OnSendText(object sender, RoutedEventArgs e)
    {
        if (_sending) return;
        var text = InputBox.Text.Trim();
        if (text.Length == 0) return;
        _sending = true;
        Notice.Text = string.Empty;
        try
        {
            var result = await _client.SendDeviceMessageAsync(_identity, _peerId, "text", text);
            if (result.Message is { } saved)
            {
                Merge(saved);
                InputBox.Clear();
                Notice.Text = result.Delivered ? string.Empty : "对方当前离线，已存到服务器，等对方上线后能看到";
            }
            else
            {
                Notice.Text = "发送失败：服务端没有回消息";
            }
        }
        catch (Exception ex)
        {
            Notice.Text = "发送失败：" + Outcome<string>.Describe(ex);
        }
        finally
        {
            _sending = false;
        }
    }

    private async void OnSendFile(object sender, RoutedEventArgs e)
    {
        if (_sending) return;
        var dialog = new OpenFileDialog { Title = "选择要当面发送的文件" };
        if (dialog.ShowDialog(this) != true) return;

        _sending = true;
        Notice.Text = string.Empty;
        try
        {
            var path = dialog.FileName;
            var info = new FileInfo(path);
            if (info.Length > 100L * 1024 * 1024 * 1024)
            {
                Notice.Text = "文件超过 100 GB 上限";
                return;
            }

            var sha = await HashAsync(path);
            var mime = MimeOf(path);
            var sent = await _client.SendDeviceMessageAsync(_identity, _peerId, "file", null,
                new OutgoingFile(info.Name, info.Length, mime, sha));
            if (sent.Message is not { } message)
            {
                Notice.Text = "文件消息登记失败";
                return;
            }

            Merge(message);
            if (!_peerRow.Online)
            {
                // 直连没有离线兜底：不标失败就会一直停在"等待直传"
                var failed = await _client.UpdateDeviceFileStatusAsync(_identity, _peerId, message.Id, "failed");
                if (failed is { } updated) Merge(updated);
                Notice.Text = "对方不在线，文件没有发出去（不会走服务器中转）";
                return;
            }

            _ = _peer.SendAsync(_identity, _peerId, message, path, mime);
        }
        catch (Exception ex)
        {
            Notice.Text = "文件发送失败：" + Outcome<string>.Describe(ex);
        }
        finally
        {
            _sending = false;
        }
    }

    private void OnOpenFile(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not string path || path.Length == 0) return;
        try
        {
            Process.Start(new ProcessStartInfo(path) { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            Notice.Text = "打不开文件：" + Outcome<string>.Describe(ex);
        }
    }

    private void OnTransferChanged(PeerTransferState state)
    {
        Dispatcher.BeginInvoke(() =>
        {
            if (_byId.TryGetValue(state.MsgId, out var line)) ApplyTransfer(line, state);
        });
    }

    private void OnFileReceived(string msgId, string path)
    {
        Dispatcher.BeginInvoke(() =>
        {
            _receivedPaths[msgId] = path;
            if (_byId.TryGetValue(msgId, out var line)) line.MarkPath(path, "已收到");
        });
    }

    private static void ApplyTransfer(ChatLine line, PeerTransferState state)
    {
        var pct = state.Total > 0 ? (int)Math.Clamp(state.Done * 100 / state.Total, 0, 100) : 0;
        switch (state.Status)
        {
            case "connecting":
                line.SetStatus("正在连接对方…", 0);
                break;
            case "sending":
                line.SetStatus($"直传中 {pct}%", pct);
                break;
            case "receiving":
                line.SetStatus($"接收中 {pct}%", pct);
                break;
            case "sent":
                line.SetStatus("已发送", 100);
                break;
            case "received":
                line.SetStatus("已收到", 100);
                break;
            case "failed":
                line.SetStatus("直传失败：" + (state.Error ?? "网络不通"), 0);
                break;
        }
    }

    private static async Task<string> HashAsync(string path)
    {
        await using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read,
            64 * 1024, useAsync: true);
        using var sha = SHA256.Create();
        return Convert.ToHexString(await sha.ComputeHashAsync(stream)).ToLowerInvariant();
    }

    private static string FormatBytes(long bytes) => bytes switch
    {
        < 1024 => $"{bytes} B",
        < 1024 * 1024 => $"{bytes / 1024.0:0.#} KB",
        < 1024L * 1024 * 1024 => $"{bytes / (1024.0 * 1024):0.#} MB",
        _ => $"{bytes / (1024.0 * 1024 * 1024):0.#} GB"
    };

    private static string MimeOf(string path) => Path.GetExtension(path).ToLowerInvariant() switch
    {
        ".png" => "image/png",
        ".jpg" or ".jpeg" => "image/jpeg",
        ".gif" => "image/gif",
        ".webp" => "image/webp",
        ".pdf" => "application/pdf",
        ".zip" => "application/zip",
        ".7z" => "application/x-7z-compressed",
        ".mp4" => "video/mp4",
        ".mp3" => "audio/mpeg",
        ".txt" => "text/plain",
        _ => "application/octet-stream"
    };
}

/// <summary>一条气泡。文件那一格的状态会随直传进度原地改，因此每条都要能被通知。</summary>
public sealed class ChatLine : INotifyPropertyChanged
{
    private string _status;
    private int _progress;
    private string _localPath = "";
    private Visibility _openVisibility = Visibility.Collapsed;

    public ChatLine(string msgId, bool mine, bool isFile, string text, string fileName, string fileMeta,
        long createdAt, string fileStatus)
    {
        MsgId = msgId;
        Mine = mine;
        IsFile = isFile;
        Text = text;
        FileName = fileName;
        FileMeta = fileMeta;
        TimeText = DateTimeOffset.FromUnixTimeMilliseconds(createdAt).ToLocalTime()
            .ToString("MM-dd HH:mm", CultureInfo.InvariantCulture);
        _status = isFile ? StatusOf(fileStatus, mine) : "";
        _progress = isFile && fileStatus is "sent" ? 100 : 0;
    }

    public string MsgId { get; }
    public bool Mine { get; }
    public bool IsFile { get; }
    public string Text { get; }
    public string FileName { get; }
    public string FileMeta { get; }
    public string TimeText { get; }

    public HorizontalAlignment Alignment => Mine ? HorizontalAlignment.Right : HorizontalAlignment.Left;
    public string BubbleKey => Mine ? "Bg.AccentTint" : "Bg.Elevated";
    public Visibility TextVisibility => Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
    public Visibility FileVisibility => IsFile ? Visibility.Visible : Visibility.Collapsed;
    public string LocalPath => _localPath;
    public Visibility OpenVisibility => _openVisibility;

    public string Status
    {
        get => _status;
        private set => Set(ref _status, value);
    }

    public int Progress
    {
        get => _progress;
        private set => Set(ref _progress, value);
    }

    public Visibility ProgressVisibility =>
        IsFile && _progress is > 0 and < 100 ? Visibility.Visible : Visibility.Collapsed;

    public void SetStatus(string status, int progress)
    {
        Status = status;
        Progress = progress;
        Raise(nameof(ProgressVisibility));
    }

    public void MarkPath(string path, string status)
    {
        _localPath = path;
        _openVisibility = Visibility.Visible;
        Raise(nameof(LocalPath));
        Raise(nameof(OpenVisibility));
        SetStatus(status, 100);
    }

    public void SetServerStatus(string fileStatus, bool isFile)
    {
        if (!isFile || _progress is > 0 and < 100 || _localPath.Length > 0) return;
        if (fileStatus is "sent" or "received") SetStatus(StatusOf(fileStatus, Mine), 100);
        else if (fileStatus == "failed") SetStatus("直传失败", 0);
    }

    private static string StatusOf(string status, bool mine) => status switch
    {
        "sent" => mine ? "已发送" : "已收到",
        "failed" => "直传失败",
        "pending" => mine ? "等待直传" : "等待接收",
        _ => ""
    };

    public event PropertyChangedEventHandler? PropertyChanged;

    private void Set<T>(ref T field, T value, [CallerMemberName] string? name = null)
    {
        if (EqualityComparer<T>.Default.Equals(field, value)) return;
        field = value;
        Raise(name);
    }

    private void Raise(string? name) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
