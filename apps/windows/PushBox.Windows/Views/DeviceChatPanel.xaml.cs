using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using Microsoft.Win32;
using PushBox.Windows.Controls;
using PushBox.Windows.Data;
using PushBox.Windows.Net;
using PushBox.Windows.Peer;

namespace PushBox.Windows.Views;

/// <summary>主窗口右侧内嵌的设备单聊面板：文字走服务端落库同步，文件字节只走直连。</summary>
public partial class DeviceChatPanel : UserControl
{
    private const double StampGroupMs = 5 * 60 * 1000L;

    private DeviceClient? _client;
    private IdentityStore? _identities;
    private PeerTransferService? _peer;
    private DeviceStore? _store;
    private DeviceRow? _peerRow;
    private DeviceIdentity? _identity;
    private MarkdownStyle? _style;
    private string _peerId = "";
    private readonly List<ChatLine> _lines = new();
    private readonly Dictionary<string, ChatLine> _byId = new(StringComparer.Ordinal);
    private readonly Dictionary<string, DeviceChatRow> _rows = new(StringComparer.Ordinal);
    private readonly Dictionary<string, string> _receivedPaths = new(StringComparer.Ordinal);
    private bool _sending;
    private int _generation;

    public DeviceChatPanel()
    {
        InitializeComponent();
        SizeChanged += (_, _) => UpdateBubbleWidth();
    }

    public string? PeerId => _peerRow?.DeviceId;

    /// <summary>设备会话预览或资料变了：装配层据此重画主窗口消息列表。</summary>
    public event Action? ConversationChanged;

    public void Attach(DeviceClient client, IdentityStore identities, PeerTransferService? peer,
        DeviceRow peerRow, DeviceStore? store, MarkdownStyle style)
    {
        if (_peerRow?.DeviceId == peerRow.DeviceId)
        {
            _client = client;
            _identities = identities;
            _peer = peer;
            _store = store;
            var styleChanged = !ReferenceEquals(_style, style);
            _style = style;
            if (styleChanged) RebuildRows();
            RefreshPresence();
            return;
        }

        Unsubscribe();
        _client = client;
        _identities = identities;
        _peer = peer;
        _store = store;
        _peerRow = peerRow;
        _peerId = peerRow.DeviceId;
        _identity = identities.Load();
        _style = style;
        _generation++;
        ClearRows();
        Notice.Text = string.Empty;
        if (_peer is not null)
        {
            _peer.TransferChanged += OnTransferChanged;
            _peer.FileReceived += OnFileReceived;
        }

        RefreshPresence();
        var generation = _generation;
        _ = LoadAsync(generation);
        _ = RefreshPeerAsync(generation);
    }

    public void Detach()
    {
        Unsubscribe();
        _generation++;
        _peerRow = null;
        _peerId = "";
        _peer = null;
        _client = null;
        _identity = null;
        _store = null;
        _lines.Clear();
        _byId.Clear();
        _receivedPaths.Clear();
        foreach (var row in _rows.Values) row.Detach();
        _rows.Clear();
        MessageStack.Children.Clear();
        Notice.Text = string.Empty;
    }

    private void ClearRows()
    {
        _lines.Clear();
        _byId.Clear();
        _receivedPaths.Clear();
        foreach (var row in _rows.Values) row.Detach();
        _rows.Clear();
        MessageStack.Children.Clear();
    }

    private void Unsubscribe()
    {
        if (_peer is null) return;
        _peer.TransferChanged -= OnTransferChanged;
        _peer.FileReceived -= OnFileReceived;
    }

    private void RefreshPresence()
    {
        if (_peerRow is null)
        {
            PresenceText.Text = string.Empty;
            return;
        }

        PresenceText.Text = _peerRow.Revoked
            ? "已吊销"
            : _peerRow.Online
                ? (_peerRow.HasDirect ? $"在线 · {_peerRow.RouteText}可直传" : "在线（未开直传）")
                : "离线 · 文件需等对方上线";
    }

    private async Task RefreshPeerAsync(int generation)
    {
        if (_client is null || _identity is null) return;
        var peerId = _peerId;
        try
        {
            var list = await _client.DevicesAsync(_identity).ConfigureAwait(false);
            if (generation != _generation) return;
            var info = list.FirstOrDefault(d => d.DeviceId == peerId);
            if (info is null) return;
            var row = DeviceRow.Of(info);
            await Dispatcher.InvokeAsync(() =>
            {
                if (generation != _generation) return;
                _peerRow = row;
                RefreshPresence();
                _store?.UpdateDeviceConversationProfile(peerId, row.Name, row.Platform);
            });
        }
        catch (Exception)
        {
            // 设备列表刷新失败只影响在线/直连提示，不影响已有聊天
        }
    }

    private async Task LoadAsync(int generation)
    {
        if (_client is null || _identity is null) return;
        try
        {
            var page = await _client.DeviceMessagesAsync(_identity, _peerId).ConfigureAwait(false);
            if (generation != _generation) return;
            var messages = page.Messages;
            await Dispatcher.InvokeAsync(() =>
            {
                if (generation != _generation) return;
                foreach (var frame in messages) Merge(frame, recordPreview: false);
                var latest = messages.OrderBy(m => m.CreatedAt).ThenBy(m => m.Seq).LastOrDefault();
                if (latest != null) RecordPreview(latest);
                ScrollToEnd();
            });
        }
        catch (Exception e)
        {
            if (generation != _generation) return;
            await Dispatcher.InvokeAsync(() =>
            {
                if (generation == _generation) Notice.Text = "历史加载失败：" + Outcome<string>.Describe(e);
            });
        }
    }

    /// <summary>长连接推来的一条 dm；历史里已有的同 id 消息只更新状态。</summary>
    public void HandleMessage(DeviceMessageFrame frame)
    {
        if (_peerId.Length == 0) return;
        if (frame.FromDevice != _peerId && frame.ToDevice != _peerId) return;
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(() => Merge(frame));
            return;
        }

        Merge(frame);
    }

    private void Merge(DeviceMessageFrame frame, bool recordPreview = true)
    {
        if (_byId.TryGetValue(frame.Id, out var existing))
        {
            existing.SetServerStatus(frame.FileStatus, frame.IsFile);
            if (_receivedPaths.TryGetValue(frame.Id, out var received))
                existing.MarkPath(received, "已收到");
            else if (frame.IsFile && !existing.Mine
                     && _peer?.FindReceivedPath(frame.Id, frame.FileName) is { } found)
                existing.MarkPath(found, "已收到");
            if (recordPreview) RecordPreview(frame);
            return;
        }

        var mine = _identity is not null && frame.FromDevice == _identity.DeviceId;
        var line = new ChatLine(frame.Id, mine, frame.IsFile, frame.Body ?? "", frame.FileName ?? "",
            frame.IsFile ? FormatBytes(frame.FileSize) : "", frame.CreatedAt, frame.FileStatus);
        var previous = _lines.Count > 0 ? _lines[^1] : null;
        _byId[frame.Id] = line;
        _lines.Add(line);
        AddRow(line, previous);
        if (_receivedPaths.TryGetValue(frame.Id, out var path)) line.MarkPath(path, "已收到");
        else if (frame.IsFile && !mine && _peer is not null)
        {
            var local = _peer.ReceivedPath(frame.Id) ?? _peer.FindReceivedPath(frame.Id, frame.FileName);
            if (local != null) line.MarkPath(local, "已收到");
        }

        var state = _peer?.StateOf(frame.Id);
        if (state != null) ApplyTransfer(line, state);
        if (recordPreview) RecordPreview(frame);
        ScrollToEnd();
    }

    private void AddRow(ChatLine line, ChatLine? previous)
    {
        if (_style is not { } style) return;
        // 与推送时间线同一套分节：换天给日期头，首条 / 超过 5 分钟 / 跨天才给时间戳
        var dayChanged = previous is null || !string.Equals(previous.DayKey, line.DayKey, StringComparison.Ordinal);
        var showStamp = previous is null || dayChanged || line.CreatedAt - previous.CreatedAt > StampGroupMs;
        var row = new DeviceChatRow(line, dayChanged, showStamp ? line.StampText : string.Empty,
            _peerRow?.Name ?? _peerId, style, OpenPath);
        _rows[line.MsgId] = row;
        MessageStack.Children.Add(row);
        UpdateBubbleWidth();
    }

    private void RebuildRows()
    {
        if (_style is not { } style) return;
        foreach (var row in _rows.Values) row.Detach();
        _rows.Clear();
        MessageStack.Children.Clear();
        ChatLine? previous = null;
        foreach (var line in _lines)
        {
            var dayChanged = previous is null || !string.Equals(previous.DayKey, line.DayKey, StringComparison.Ordinal);
            var showStamp = previous is null || dayChanged || line.CreatedAt - previous.CreatedAt > StampGroupMs;
            var row = new DeviceChatRow(line, dayChanged, showStamp ? line.StampText : string.Empty,
                _peerRow?.Name ?? _peerId, style, OpenPath);
            _rows[line.MsgId] = row;
            MessageStack.Children.Add(row);
            previous = line;
        }
        UpdateBubbleWidth();
    }

    private void UpdateBubbleWidth()
    {
        var width = ActualWidth;
        if (!double.IsFinite(width) || width <= 0) return;
        // 与频道时间线同一个 72% 上限，再扣掉头像 40 + 间距 8（气泡本体最大宽）
        var max = Math.Max(160, MainModel.BubbleMaxWidth(width, false) - 48);
        foreach (var row in _rows.Values) row.SetBubbleMaxWidth(max);
    }

    private void RecordPreview(DeviceMessageFrame frame)
    {
        if (_store is null || _peerId.Length == 0) return;
        _store.TouchDeviceConversation(_peerId, PreviewOf(frame), frame.CreatedAt);
        ConversationChanged?.Invoke();
    }

    private static string PreviewOf(DeviceMessageFrame frame)
    {
        var raw = frame.IsFile
            ? "[文件] " + (string.IsNullOrWhiteSpace(frame.FileName) ? "文件" : frame.FileName)
            : (frame.Body ?? "").Trim();
        return raw.Length > 120 ? raw.Substring(0, 120) + "…" : raw;
    }

    private void ScrollToEnd()
    {
        if (_lines.Count == 0) return;
        MessageStack.UpdateLayout();
        MessageScroll.ScrollToEnd();
    }

    private void OnInputPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Enter) return;
        if ((Keyboard.Modifiers & ModifierKeys.Shift) != 0) return;
        e.Handled = true;
        _ = SendTextAsync();
    }

    private async void OnSendText(object sender, RoutedEventArgs e) => await SendTextAsync();

    private async Task SendTextAsync()
    {
        if (_sending || _client is null || _identity is null || _peerId.Length == 0) return;
        var text = InputBox.Text.Trim();
        if (text.Length == 0) return;
        var generation = _generation;
        _sending = true;
        Notice.Text = string.Empty;
        try
        {
            var result = await _client.SendDeviceMessageAsync(_identity, _peerId, "text", text);
            if (generation != _generation) return;
            if (result.Message is { } saved)
            {
                Merge(saved);
                InputBox.Clear();
                InputBox.Focus();
                Notice.Text = result.Delivered ? string.Empty : "对方当前离线，已存到服务器，等对方上线后能看到";
            }
            else
            {
                Notice.Text = "发送失败：服务端没有回消息";
            }
        }
        catch (Exception ex)
        {
            if (generation == _generation) Notice.Text = "发送失败：" + Outcome<string>.Describe(ex);
        }
        finally
        {
            _sending = false;
        }
    }

    private async void OnSendFile(object sender, RoutedEventArgs e)
    {
        if (_sending || _client is null || _identity is null || _peerId.Length == 0) return;
        var generation = _generation;
        var dialog = new OpenFileDialog { Title = "选择要当面发送的文件" };
        if (dialog.ShowDialog(Window.GetWindow(this)) != true) return;
        if (generation != _generation) return;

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
            if (generation != _generation) return;
            var mime = MimeOf(path);
            var peerId = _peerId;
            var sent = await _client.SendDeviceMessageAsync(_identity, peerId, "file", null,
                new OutgoingFile(info.Name, info.Length, mime, sha));
            if (generation != _generation) return;
            if (sent.Message is not { } message)
            {
                Notice.Text = "文件消息登记失败";
                return;
            }

            Merge(message);
            if (_peerRow is null || !_peerRow.Online)
            {
                await RefreshPeerAsync(_generation);
                if (generation != _generation) return;
            }
            if (_peerRow is null || !_peerRow.Online)
            {
                // 直连没有离线兜底：不标失败就会一直停在"等待直传"
                var failed = await _client.UpdateDeviceFileStatusAsync(_identity, peerId, message.Id, "failed");
                if (generation != _generation) return;
                if (failed is { } updated) Merge(updated);
                Notice.Text = "对方不在线，文件没有发出去（不会走服务器中转）";
                return;
            }

            if (_peer is null)
            {
                var failed = await _client.UpdateDeviceFileStatusAsync(_identity, peerId, message.Id, "failed");
                if (generation != _generation) return;
                if (failed is { } updated) Merge(updated);
                Notice.Text = "直连服务未启动，文件没有发出去";
                return;
            }

            _ = _peer.SendAsync(_identity, peerId, message, path, mime);
        }
        catch (Exception ex)
        {
            if (generation == _generation) Notice.Text = "文件发送失败：" + Outcome<string>.Describe(ex);
        }
        finally
        {
            _sending = false;
        }
    }

    private void OpenPath(string path)
    {
        if (path.Length == 0) return;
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

/// <summary>
/// 一条设备消息的行：复用推送气泡的外壳与正文渲染；文件那一格的状态/进度/打开文件随 ChatLine 原地更新。
/// </summary>
internal sealed class DeviceChatRow : StackPanel
{
    private const string OpenFileGlyph = "\uE8E5";

    private readonly ChatLine _line;
    private readonly Action<string> _openFile;
    private readonly DeviceBubbleView _bubble;
    private readonly TextBlock? _status;
    private readonly Border? _progressTrack;
    private readonly Border? _progressFill;
    private readonly StackPanel? _openLine;

    public DeviceChatRow(ChatLine line, bool dividerBefore, string stamp, string peerName,
        MarkdownStyle style, Action<string> openFile)
    {
        _line = line;
        _openFile = openFile;
        Orientation = Orientation.Vertical;
        // 与频道时间线每条之间的 8px 一致
        Margin = new Thickness(0, 0, 0, 8);

        if (dividerBefore)
            Children.Add(BubbleView.Divider(TimeFormat.DateLabel(line.CreatedAt), style));

        var body = new StackPanel();
        if (line.IsFile)
        {
            body.Children.Add(new TextBlock
            {
                Text = line.FileName,
                FontFamily = style.Body,
                FontSize = MarkdownStyle.BodySize,
                FontWeight = FontWeights.SemiBold,
                TextWrapping = TextWrapping.Wrap,
                Foreground = style.Text
            });
            body.Children.Add(new TextBlock
            {
                Text = line.FileMeta,
                FontFamily = style.Body,
                FontSize = MarkdownStyle.SmallSize,
                Foreground = style.Muted,
                Margin = new Thickness(0, 4, 0, 0)
            });

            _progressTrack = new Border
            {
                Height = 4,
                Margin = new Thickness(0, 8, 0, 0),
                CornerRadius = new CornerRadius(2),
                Background = style.BubbleBorder,
                ClipToBounds = true,
                Visibility = line.ProgressVisibility
            };
            _progressFill = new Border
            {
                Background = style.Link,
                CornerRadius = new CornerRadius(2),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            _progressTrack.Child = _progressFill;
            _progressTrack.SizeChanged += (_, _) => UpdateProgressWidth();
            body.Children.Add(_progressTrack);

            _status = new TextBlock
            {
                Text = line.Status,
                FontFamily = style.Body,
                FontSize = MarkdownStyle.SmallSize,
                Foreground = style.Muted,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 6, 0, 0),
                Visibility = line.Status.Length > 0 ? Visibility.Visible : Visibility.Collapsed
            };
            body.Children.Add(_status);

            _openLine = ActionLink("打开文件", OpenFileGlyph, style, () => _openFile(_line.LocalPath));
            _openLine.Visibility = line.OpenVisibility;
            body.Children.Add(_openLine);
            body.MinWidth = 200;
        }
        else if (line.Text.Trim().Length > 0)
        {
            body.Children.Add(new SelectableBody(Markdown.BlocksFor(line.Text), style));
        }

        _bubble = DeviceBubbleView.Build(body, line.Mine ? "我" : peerName, line.Mine, stamp, style);
        Children.Add(_bubble);
        line.PropertyChanged += OnLineChanged;
        Sync();
    }

    public void SetBubbleMaxWidth(double maxWidth) => _bubble.SetBubbleMaxWidth(maxWidth);

    public void Detach() => _line.PropertyChanged -= OnLineChanged;

    private void OnLineChanged(object? sender, PropertyChangedEventArgs e) => Sync();

    private void Sync()
    {
        if (_status is not null)
        {
            _status.Text = _line.Status;
            _status.Visibility = _line.Status.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        }

        if (_progressTrack is not null)
        {
            _progressTrack.Visibility = _line.ProgressVisibility;
            UpdateProgressWidth();
        }

        if (_openLine is not null) _openLine.Visibility = _line.OpenVisibility;
    }

    private void UpdateProgressWidth()
    {
        if (_progressTrack is null || _progressFill is null) return;
        var width = _progressTrack.ActualWidth;
        if (!double.IsFinite(width) || width <= 0) return;
        _progressFill.Width = width * Math.Clamp(_line.Progress, 0, 100) / 100.0;
    }

    private static StackPanel ActionLink(string text, string glyph, MarkdownStyle style, Action run)
    {
        var panel = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            Margin = new Thickness(0, 6, 0, 0),
            Cursor = Cursors.Hand
        };
        panel.Children.Add(new TextBlock
        {
            Text = glyph,
            FontFamily = style.Icon,
            FontSize = MarkdownStyle.LabelSize,
            Foreground = style.Link,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 4, 0)
        });
        panel.Children.Add(new TextBlock
        {
            Text = text,
            FontFamily = style.Body,
            FontSize = MarkdownStyle.LabelSize,
            Foreground = style.Link,
            VerticalAlignment = VerticalAlignment.Center
        });
        panel.MouseLeftButtonUp += (_, _) => run();
        return panel;
    }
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
        CreatedAt = createdAt;
        _status = isFile ? StatusOf(fileStatus, mine) : "";
        _progress = isFile && fileStatus is "sent" ? 100 : 0;
    }

    public string MsgId { get; }
    public bool Mine { get; }
    public bool IsFile { get; }
    public string Text { get; }
    public string FileName { get; }
    public string FileMeta { get; }
    public long CreatedAt { get; }
    public string StampText => TimeFormat.Stamp(CreatedAt);
    public string DayKey => TimeFormat.DayKey(CreatedAt);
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
