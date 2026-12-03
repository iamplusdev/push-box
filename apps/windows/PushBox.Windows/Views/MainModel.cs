using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using PushBox.Windows.Data;
using PushBox.Windows.Logging;
using PushBox.Windows.Net;
using PushBox.Windows.Sync;

namespace PushBox.Windows.Views;

public sealed record ConversationItem(string ChannelNo, string SenderId, string DisplayName,
    string? Summary, long LastMsgAt, int UnreadCount, bool Pinned, bool Muted, string? LastLevel,
    long LastReadSeq, string? AvatarPath = null)
{
    /// <summary>右上角那一格：今天给时分，更早给日期——上周的消息显示成"14:32"会被读成今天刚到。</summary>
    public string ClockText => TimeFormat.ListClock(LastMsgAt);

    /// <summary>§4.5 的头像对象标识：sender_id 的 sha256，本机能算出来，不等 <c>sender_avatar</c> 那一列。</summary>
    public string AvatarToken => DeviceClient.AvatarTokenFor(SenderId);

    /// <summary>Android 那边未读不是红点而是纯数字，&gt;99 收敛成 "99+"（§9.1 的 badge.unread 只上颜色）。</summary>
    public string? UnreadText => UnreadCount <= 0 ? null : UnreadCount > 99 ? "99+" : UnreadCount.ToString();

    /// <summary>置顶/静音在 Android 是名称后面追加的灰字，不是图标；照抄。</summary>
    public string FlagsText
    {
        get
        {
            var flags = new List<string>();
            if (Pinned) flags.Add("置顶");
            if (Muted) flags.Add("静音");
            return flags.Count == 0 ? string.Empty : " · " + string.Join(" · ", flags);
        }
    }

    /// <summary>§9.1 的克制口径：info 不着色，所以只有 warning/error 才有会话行小圆点。</summary>
    public string? LevelDotKey => TimeFormat.LevelAccent(LastLevel);
}

public abstract record TimelineItem;

public sealed record DateDivider(string Label) : TimelineItem;

public sealed record MessageItem(string MsgId, long Seq, string ChannelNo, string SenderId,
    string Text, string Level, string? MsgTypeLabel, long CreatedAt, int MediaCount, string? MediaStatus,
    string? LinkUrl, bool Truncated = false, bool Expanding = false,
    string? SenderName = null, string? SenderAvatarToken = null, bool ShowTimestamp = true,
    int? MediaW = null, int? MediaH = null)
    : TimelineItem
{
    public string StampText => TimeFormat.Stamp(CreatedAt);
    public string DayKey => TimeFormat.DayKey(CreatedAt);

    /// <summary>气泡左侧 3dp 竖条：info 没有（与 Android 的 levelAccent 同一张表）。</summary>
    public string? AccentKey => TimeFormat.LevelAccent(Level);

    /// <summary>
    /// §5.2 那句"展开全文"（Android 的 message_fulltext / message_fulltext_loading 两行文案）。
    /// 取回成功后库里 <c>truncated</c> 被清掉，这一行跟着消失，所以它只在"还没展开"时出现。
    /// </summary>
    public string? ExpandLabel => Truncated ? Expanding ? "全文取回中…" : "展开全文" : null;
}

/// <summary>
/// 一条搜索命中：本地与服务端统一成这个形状才能合并、去重、并排渲染（Android 的 SearchEntry 同理）。
/// <see cref="FromServer"/> 不进文案，由 <see cref="SourceLabel"/> 落成行尾那句"本机/服务端"。
/// </summary>
public sealed record SearchItem(string Id, string ChannelNo, string SenderId, string SenderName,
    string Text, long CreatedAt, bool FromServer)
{
    public string SourceLabel => FromServer ? "服务端" : "本机";
    public string DateText => TimeFormat.DateLabel(CreatedAt);
}

/// <summary>服务端翻回来的一页旧历史：行与本地库同一形状，才拼得进同一棵时间线。</summary>
public sealed record OlderHistoryPage(IReadOnlyList<MessageRow> Rows, bool HasMore);

/// <summary>
/// 7 天窗口翻到沿之后的出口。模型不碰网络也不认识身份：窗口那层把它接到
/// <c>DeviceClient.BeforeAsync</c> 上，用例里则直接给一页假数据。
/// </summary>
public delegate Task<OlderHistoryPage?> OlderHistoryFetcher(string channelNo, string senderId,
    long beforeSeq, CancellationToken ct);

/// <summary>时间格式与日期分节，除会话列表的 <see cref="TimeFormat.ListClock"/>（跨天要能分辨，Windows 独有）外
/// 逐条对齐 Android 的 clock/stamp/dayKey/dateLabel。</summary>
public static class TimeFormat
{
    private const long DayMs = 24L * 60 * 60 * 1000;

    private static readonly string[] AccentKeys = { "Level.Error", "Level.Warning" };

    public static string Clock(long millis) =>
        millis <= 0 ? string.Empty : Local(millis).ToString("HH:mm", CultureInfo.InvariantCulture);

    public static string Stamp(long millis) =>
        millis <= 0 ? string.Empty : Local(millis).ToString("MM-dd HH:mm", CultureInfo.InvariantCulture);

    /// <summary>天键用 yyyyMMdd：跨年时前四位天然把两年分开，分节判定就是它跟前一条比。</summary>
    public static string DayKey(long millis) =>
        Local(millis).ToString("yyyyMMdd", CultureInfo.InvariantCulture);

    public static string DateLabel(long millis)
    {
        if (millis <= 0) return string.Empty;
        var now = DateTimeOffset.Now.ToUnixTimeMilliseconds();
        var today = DayKey(now);
        var day = DayKey(millis);
        if (day == today) return "今天";
        // "昨天"按 24 小时前那一格的天键算，与 Android 完全一致（夏令时边界的口径也因此一致）
        if (day == DayKey(now - DayMs)) return "昨天";
        return day.Substring(0, 4) == today.Substring(0, 4)
            ? Local(millis).ToString("M月d日", CultureInfo.InvariantCulture)
            : Local(millis).ToString("yyyy年M月d日", CultureInfo.InvariantCulture);
    }

    /// <summary>把库里的日键（yyyy-MM-dd，本地时区）说成跟分节头一样的中文短式：今天/昨天/M月d日/yyyy年M月d日。</summary>
    public static string DayLabel(string day)
    {
        if (!DateTime.TryParseExact(day, "yyyy-MM-dd", CultureInfo.InvariantCulture,
                DateTimeStyles.None, out var local)) return day;
        return DateLabel(new DateTimeOffset(local).ToUnixTimeMilliseconds());
    }

    public static string ListClock(long millis) => ListClock(millis, DateTimeOffset.Now.ToUnixTimeMilliseconds());

    /// <summary>
    /// 会话列表右上角那一格。当天只给时分（同一天的消息按它排序）；昨天与更早必须说清是哪一天，
    /// 否则上周的消息显示成"14:32"像是今天刚到。当年沿用分节头那套中文短式，跨年补年份但写成斜杠——
    /// 列表最窄只有 200，中文的"2025年12月12日"会把名称列挤没（分节头在消息区，不受这条约束）。
    /// </summary>
    public static string ListClock(long millis, long now)
    {
        if (millis <= 0) return string.Empty;
        var day = DayKey(millis);
        if (day == DayKey(now)) return Clock(millis);
        if (day == DayKey(now - DayMs)) return "昨天";
        var local = Local(millis);
        return day.Substring(0, 4) == DayKey(now).Substring(0, 4)
            ? local.ToString("M月d日", CultureInfo.InvariantCulture)
            : local.ToString("yyyy/M/d", CultureInfo.InvariantCulture);
    }

    /// <summary>资源字典里颜色 token 的键名；返回 null 就是"不着色"，比返回一个透明色更好读。</summary>
    public static string? LevelAccent(string? level) => level switch
    {
        "error" => AccentKeys[0],
        "warning" => AccentKeys[1],
        _ => null
    };

    /// <summary>§7.4 的类型标签：非纯文本才给一个可见类型，text 返回 null（Android 的 typeLabel 同表）。</summary>
    public static string? TypeLabel(string msgType) => msgType switch
    {
        "markdown" => "Markdown",
        "image" => "图片",
        "file" => "文件",
        "audio" => "音频",
        "video" => "视频",
        "link" => "链接",
        _ => null
    };

    private static DateTime Local(long millis) =>
        DateTimeOffset.FromUnixTimeMilliseconds(millis).LocalDateTime;
}

/// <summary>
/// 主窗口的全部判定都在这儿（W5 定下的口径：XAML 只放控件）。它不引用任何 WPF 类型，
/// 所以会话排序、筛选、日期分节、两段搜索合并这些能被普通用例直接断言。
/// </summary>
public sealed class MainModel
{
    /// <summary>窄窗口退化单栏的分界（§8.1）。设备无关单位，与 XAML 里的宽度同一基准。</summary>
    public const double NarrowPaneBelow = 720;

    /// <summary>最左侧菜单栏的宽度（图标按钮 + 连接状态）。</summary>
    public const double MenuColumnWidth = 60;

    /// <summary>会话列表的默认宽，也是用户拖过之后没记住任何值时的回退。</summary>
    public const double ListDefaultWidth = 260;

    /// <summary>会话列表拖拽的上下限。宽屏时夹住，窄屏时必须放开——见 <see cref="PaneLayoutFor"/>。</summary>
    public const double ListMinWidth = 200;
    public const double ListMaxWidth = 400;

    /// <summary>列表与对话区之间那条分割线（同时是拖拽手柄）的宽度。</summary>
    public const double SplitterColumnWidth = 4;

    public const int PageLimit = 50;

    /// <summary>
    /// 本地展示窗口的跨度：一次打开只看这条会话最近 7 天。基准是**会话自己的最新一条**而不是墙钟——
    /// 两个月没人发消息的会话若按墙钟切，一点开就是空白，那反而像消息丢了。
    /// 更早的部分滚到上沿时再向服务端要（<see cref="FetchOlderAsync"/>），且只在屏上、不落库。
    /// </summary>
    public const long DisplayWindowMs = 7L * 24 * 60 * 60 * 1000;

    /// <summary>§9.2 的气泡最大宽占比：宽栏 72%，窄屏（单栏）78%。</summary>
    public const double WideBubbleFraction = 0.72;

    public const double NarrowBubbleFraction = 0.78;

    /// <summary>再封一道绝对上限：1080p 全屏时 72% 有 1300 多像素，一行正文长到眼睛跟不上。</summary>
    public const double TimelineMaxWidth = 900;

    private readonly DeviceStore _db;
    private readonly IdentityStore _identities;
    private readonly ReadReporter _reporter;
    private readonly SearchService _search;
    private readonly DeleteReporter _deletions;
    private readonly FulltextService? _fulltexts;
    private readonly OlderHistoryFetcher? _fetchOlder;

    private ConversationItem? _selected;

    /// <summary>正在等全文回捞的那几条（只影响这一行的文案，不改库里的任何状态）。</summary>
    private readonly HashSet<string> _expanding = new(StringComparer.Ordinal);

    /// <summary>
    /// 每轮 Refresh 都从库里重铺整条时间线：内容没变的行复用上一轮的 record 实例，
    /// 只给新到或改过的行分配。一条会话一桶（最多四桶），空闲预热换着铺别的会话时
    /// 不会把当下这屏的桶挤掉。
    /// </summary>
    private const int RememberedTimelineBuckets = 4;
    private readonly Dictionary<(string ChannelNo, string SenderId), Dictionary<string, MessageItem>>
        _timelineBuckets = new();
    private readonly List<(string ChannelNo, string SenderId)> _timelineBucketOrder = new();

    /// <summary>日期头按标签复用：同一天在哪儿都长得一样，是纯值对象。</summary>
    private readonly Dictionary<string, DateDivider> _dividers = new(StringComparer.Ordinal);

    /// <summary>当前时间线窗口的**上界**（取这一批时用的 from_seq）：打开会话时是"最新"，之后不变。</summary>
    private long _windowBelow = long.MaxValue;

    /// <summary>下一页的边界，只由 <see cref="LoadEarlier"/> 往前推（见该方法）。</summary>
    private long _olderThanSeq = long.MaxValue;

    private List<MessageRow> _window = new();

    /// <summary>7 天窗口的下沿（毫秒）：比它早的本地行不出现在屏上，打开会话时定死。</summary>
    private long _windowFloor;

    /// <summary>本地已经翻到窗口下沿（或库底），再往上只剩服务端那一路。</summary>
    private bool _localExhausted;

    /// <summary>服务端翻回来的旧历史：只在屏上，不落库。正序，且永远排在 <see cref="_window"/> 前面。</summary>
    private readonly List<MessageRow> _olderHistory = new();

    private bool _loadingOlder;
    private bool _olderFailed;

    /// <summary>服务端那边还翻不翻得动；null = 还没问过。</summary>
    private bool? _serverHasMore;

    /// <summary>日期筛选选中的那一天（yyyy-MM-dd，本地时区）；null = 不筛，看常规时间线。</summary>
    private string? _dateFilterDay;

    /// <summary>筛选一屏最多铺多少条：按天翻历史不是导出，只是给库加一道上限。</summary>
    public const int DayLimit = 1000;

    /// <summary>换会话就加一：上一次请求晚回来时据此判断"这页已经不归这一屏了"。</summary>
    private int _historyGeneration;

    private List<SearchItem> _results = new();

    public MainModel(DeviceStore db, IdentityStore identities, ReadReporter reporter, SearchService search,
        DeleteReporter deletions, FulltextService? fulltexts = null, OlderHistoryFetcher? fetchOlder = null)
    {
        _db = db;
        _identities = identities;
        _reporter = reporter;
        _search = search;
        _deletions = deletions;
        _fulltexts = fulltexts;
        _fetchOlder = fetchOlder;
    }

    /// <summary>状态变了就该重画：列表、时间线、搜索结果都从这里现取，所以不需要自己维护集合。</summary>
    public event Action? Changed;

    public ConversationItem? Selected => _selected;

    /// <summary>搜索框里的词，只为回显高亮范围；真正的查询参数在 <see cref="SearchAsync"/> 那次调用里。</summary>
    public string SearchTerm { get; private set; } = string.Empty;
    public bool IsSearching { get; private set; }
    public IReadOnlyList<SearchItem> Results => _results;
    public string? SearchError { get; private set; }

    /// <summary>§7.4 的"仅本会话"开关：给了作用域就只查当前这条会话线（对话页那个框）。</summary>
    public bool SearchInsideConversation { get; set; }

    /// <summary>左栏那一整张会话表（带未读与 level 两个相关子查询）：一轮重画只问一趟，
    /// 托盘那个角标用的是同一份。只要某<b>一条</b>会话线——打开、置顶、改名——都走
    /// <see cref="DeviceStore.FindConversation"/> 的主键点查，别为它扫整张表。</summary>
    public IReadOnlyList<ConversationItem> Conversations() =>
        _db.Conversations().Select(AsItem).ToList();

    /// <summary>托盘那一行的未读总数（§7.3 的角标在 PC 上没有 launcher 可挂，落点是 tooltip）。</summary>
    public int TotalUnread() => Conversations().Sum(c => c.UnreadCount);

    /// <summary>日期筛选状态：指哪一天、怎么称呼它。窗口只照抄，不自己判断。</summary>
    public bool IsDateFiltered => _dateFilterDay is not null;

    public string? DateFilterDay => _dateFilterDay;

    public string DateFilterLabel =>
        _dateFilterDay is null ? string.Empty : TimeFormat.DayLabel(_dateFilterDay);

    /// <summary>这条会话在本地库里占着哪几个自然日（倒序）。筛的是时间，不是正文。</summary>
    public IReadOnlyList<DeviceStore.MessageDay> MessageDays() =>
        _selected is null
            ? Array.Empty<DeviceStore.MessageDay>()
            : _db.MessageDays(_selected.ChannelNo, _selected.SenderId);

    public void SetDateFilter(string day)
    {
        if (_selected is null || string.IsNullOrWhiteSpace(day)) return;
        _dateFilterDay = day;
        Raise();
    }

    public void ClearDateFilter()
    {
        if (_dateFilterDay is null) return;
        _dateFilterDay = null;
        Raise();
    }

    /// <summary>筛了日期就只看那一天（直接查库，不走 7 天窗口那套游标）；不筛就是原来的时间线。</summary>
    public IReadOnlyList<TimelineItem> Timeline() =>
        _selected is not null && _dateFilterDay is { } day
            ? BuildTimeline(_db.MessagesOfDay(_selected.ChannelNo, _selected.SenderId, day, DayLimit), _selected)
            : BuildTimeline(DisplayRows());

    /// <summary>
    /// 只读地看一眼<b>别的</b>会话的第一屏：不动游标、不清红点、不广播，也不碰 <see cref="_window"/>。
    /// 给空闲预热用的（<see cref="MainWindow"/> 那一段），点进去走的还是 <see cref="Open"/>。
    /// 映射共用 <see cref="BuildTimeline"/>：预热建出的那棵树要能按同一个键接上，键差一个字段就白做。
    /// </summary>
    public IReadOnlyList<TimelineItem> PeekTimeline(string channelNo, string senderId)
    {
        // 会话没了（他端清空、本机删掉）就别再往下铺：主键点查一次只要零点几毫秒
        if (_db.FindConversation(channelNo, senderId) is not { } row) return Array.Empty<TimelineItem>();
        return BuildTimeline(_db.MessagesPage(channelNo, senderId, long.MaxValue, PageLimit).ToList(), AsItem(row));
    }

    // ---- 空态的三态（加载中 / 空 / 没取回来）-------------------------------------------------------

    /// <summary>空态的三张脸。窗口刚建出来是"还在取"：这台机器可能只是还没把历史取回来，
    /// 这时候说"还没有消息"是替服务端下结论。</summary>
    public enum EmptyPhase
    {
        Loading,
        Ready,
        Failed
    }

    /// <summary>空态底下那颗按钮指向哪一条路。没话可做时整颗收起来（<see cref="None"/>）。</summary>
    public enum EmptyAction
    {
        None,
        CreateChannel,
        Retry
    }

    /// <summary>空态那一块要画的东西：标题、说明、按钮去向。窗口只负责照抄，不再自己拼文案。</summary>
    public readonly record struct EmptyState(string Title, string Detail, EmptyAction Action);

    private EmptyPhase _phase = EmptyPhase.Loading;

    /// <summary>开机回放走到哪一步。三张脸只在 <see cref="EndRestore"/> 之后才换成后两张。</summary>
    public EmptyPhase Phase => _phase;

    /// <summary>回放开始（开机那一次或用户点了重试）：把上一轮的失败收起来，界面回到"正在取"。</summary>
    public void BeginRestore()
    {
        if (_phase == EmptyPhase.Loading) return;
        _phase = EmptyPhase.Loading;
        Raise();
    }

    /// <summary>
    /// 回放收工。取消（正在退出、登出）不改判定：窗口这会儿正在关，切成"失败"只会留下一次无处可看的重试。
    /// </summary>
    public void EndRestore(ReplayOutcome outcome)
    {
        var next = outcome switch
        {
            ReplayOutcome.Completed => EmptyPhase.Ready,
            ReplayOutcome.Failed => EmptyPhase.Failed,
            _ => _phase
        };
        if (next == _phase) return;
        _phase = next;
        Raise();
    }

    /// <summary>会话列表那半的空态。三句话都由 <see cref="Phase"/> 定，加载中与失败都不许说"还没有会话"。</summary>
    public EmptyState ConversationEmptyState => _phase switch
    {
        EmptyPhase.Loading => new("正在同步会话…", "第一次打开要把服务端的会话取回来", EmptyAction.None),
        EmptyPhase.Failed => new("会话没取回来", "检查服务器地址与网络连接，然后重试", EmptyAction.Retry),
        _ => new("还没有会话", "每个频道、每位发送者各成一条会话", EmptyAction.CreateChannel)
    };

    /// <summary>对话区那半的空态：打开的会话一条消息都没有时说什么。看的是同一次回放的结局。
    /// 筛了日期就只由筛选说了算——那是"这一天没有"，不是"还没有消息"。</summary>
    public EmptyState TimelineEmptyState => IsDateFiltered
        ? new("这一天没有消息", string.Empty, EmptyAction.None)
        : _phase switch
        {
            EmptyPhase.Loading => new("正在同步历史消息…", string.Empty, EmptyAction.None),
            EmptyPhase.Failed => new("历史消息没取回来", "检查网络连接，然后重试", EmptyAction.Retry),
            _ => new("还没有消息", string.Empty, EmptyAction.None)
        };

    /// <summary>
    /// 气泡那一竖列的宽度上限：§9.2 的 72%（窄屏 78%），再封在 900 之内。
    /// 传进来的是**右栏**宽度而不是窗口宽度——左栏那 320 像素里没有气泡，把它算进百分比会越算越小。
    /// </summary>
    public static double BubbleMaxWidth(double rightPaneWidth, bool narrow) =>
        Math.Round(Math.Min(900, Math.Max(0, rightPaneWidth)
            * (narrow ? NarrowBubbleFraction : WideBubbleFraction)));

    /// <summary>一列怎么摆：给一个绝对值，或者"剩下的都给它"。
    /// 不直接用 WPF 的 GridLength，是为了让摆列的判定能在普通用例里断。</summary>
    public readonly record struct ColumnPlan(double Width, bool Star)
    {
        public static ColumnPlan Of(double width) => new(width, false);
        public static ColumnPlan Fill() => new(0, true);
    }

    /// <summary>§8.1 一次摆列要用到的全部数值：四列宽度、列表列的上下限、气泡百分比吃的那一栏。</summary>
    public readonly record struct PaneLayout(
        bool Narrow,
        ColumnPlan Menu,
        ColumnPlan List,
        ColumnPlan Splitter,
        ColumnPlan Conversation,
        double ListMinWidth,
        double ListMaxWidth,
        double RightPaneWidth)
    {
        /// <summary>星号列不受绝对上限约束；WPF 的 <c>ColumnDefinition.MaxWidth</c> 默认也是它。</summary>
        public const double NoMaxWidth = double.PositiveInfinity;
    }

    /// <summary>
    /// 摆列的唯一判定处，窗口只负责把结果抄到 <c>ColumnDefinition</c> 上。
    /// 窄屏收列表靠的是"列宽 0"，但 XAML 里列表列的 <c>MinWidth=200</c> 会把它夹回来——
    /// 只改 Width 等于没收，对话区白让 200 像素。所以窄屏必须同时把 Min/Max 放开，
    /// 回到宽屏再装回去；反过来窄屏那条"列表吃满"的星号列也会被 <c>MaxWidth=400</c> 截在半路。
    /// </summary>
    public static PaneLayout PaneLayoutFor(double windowWidth, bool hasSelection, double listWidth)
    {
        var menu = MenuColumnWidth;

        if (windowWidth >= NarrowPaneBelow)
        {
            var list = Math.Clamp(listWidth, ListMinWidth, ListMaxWidth);
            return new PaneLayout(false,
                ColumnPlan.Of(menu), ColumnPlan.Of(list), ColumnPlan.Of(SplitterColumnWidth),
                ColumnPlan.Fill(), ListMinWidth, ListMaxWidth,
                Math.Max(0, windowWidth - menu - list - SplitterColumnWidth));
        }

        var right = Math.Max(0, windowWidth - menu);
        return hasSelection
            // 打开会话：菜单留着，列表和手柄收掉，对话区吃满
            ? new PaneLayout(true,
                ColumnPlan.Of(menu), ColumnPlan.Of(0), ColumnPlan.Of(0), ColumnPlan.Fill(),
                0, PaneLayout.NoMaxWidth, right)
            // 没选会话：列表吃满，对话区收掉
            : new PaneLayout(true,
                ColumnPlan.Of(menu), ColumnPlan.Fill(), ColumnPlan.Of(0), ColumnPlan.Of(0),
                0, PaneLayout.NoMaxWidth, right);
    }

    /// <summary>开窗尺寸按工作区的这个比例封顶：写死的 1080×680 在 1366×768@150% 的可见区（约 910×512）里装不下。</summary>
    public const double WindowFitFraction = 0.9;

    /// <summary>把一个期望尺寸夹进工作区。工作区读不到（≤0）时原样返回，免得窗口被压成 0 宽。</summary>
    public static double FitToWorkArea(double desired, double workArea) =>
        workArea <= 0 ? desired : Math.Min(desired, Math.Round(workArea * WindowFitFraction));

    /// <summary>
    /// 打开一条会话：先出内容、再把红点清掉。已读上报是"本地立刻清 + 攒批上报"两件事（W9 的口径），
    /// 所以这里只调 MarkRead，不等网络。
    /// </summary>
    public void Open(string channelNo, string senderId)
    {
        // 存在性用主键点查：整张会话表（带未读与 level 两个相关子查询）不是这一句要的东西
        if (_db.FindConversation(channelNo, senderId) is null) return;

        ResetHistoryWindow();
        // 换一条会话就是新的一屏：上一条选的"只看某一天"不该带过来
        _dateFilterDay = null;
        _windowBelow = long.MaxValue;
        _olderThanSeq = long.MaxValue;
        var first = _db.MessagesPage(channelNo, senderId, _windowBelow, PageLimit).ToList();
        // 基准取这一页里最新那一条：MessagesPage 正序返回，所以是最后一行
        if (first.Count > 0) _windowFloor = first[^1].CreatedAt - DisplayWindowMs;
        _window = ClipToWindow(first);
        _reporter.MarkRead(channelNo, senderId);
        // 刚清完红点，会话行的未读数与 last_read_seq 都变了，选中项按库里的新值重取一次：
        // 时间线的"未读/已读"筛选读的就是这个游标，用旧值会把刚看过的那几条算成未读
        _selected = ReadSelected(channelNo, senderId);
        if (_selected is null)
        {
            // 就在这中间被别的端清空了：这一屏没有可展示的东西，别留一个空标题的会话
            CloseConversation();
            return;
        }

        Raise();
    }

    public void CloseConversation()
    {
        _selected = null;
        _window = new List<MessageRow>();
        _dateFilterDay = null;
        _windowBelow = long.MaxValue;
        _olderThanSeq = long.MaxValue;
        ResetHistoryWindow();
        Raise();
    }

    /// <summary>
    /// 帧刚落库时由窗口调用：把当前会话线的那一批重取一遍。它不发 <see cref="Changed"/>——
    /// 调用方紧接着就要重画，多一次广播只会多一次重画。
    /// 重取的范围是"从打开时那个上界起的 <c>已加载数 + 一页</c>"，所以往回翻过的历史不会被这次刷新削掉。
    /// 返回**这一批里新出现的条数**：§9.3 的"1 条新消息"胶囊读的就是它（用户正往上翻历史时，
    /// 窗口那半会拿着这个数堆胶囊而不是把滚动位置拽走）。
    /// </summary>
    public int Reload()
    {
        if (_selected is null) return 0;
        var known = new HashSet<string>(_window.ConvertAll(m => m.MsgId));
        _window = ClipToWindow(_db.MessagesPage(_selected.ChannelNo, _selected.SenderId, _windowBelow,
            Math.Max(PageLimit, _window.Count + PageLimit)).ToList());
        // 游标要跟着库走：他端报的已读（§5.3 的 read 帧）和 tombstone 都改的是库里的值
        _selected = ReadSelected(_selected.ChannelNo, _selected.SenderId) ?? _selected;
        var landed = 0;
        foreach (var row in _window)
        {
            if (!known.Contains(row.MsgId)) landed++;
        }

        return landed;
    }

    /// <summary>会话可能在这中间被清空（tombstone 到只剩 0 条），那就退回"没有选中"而不是拿旧值撑着一个空窗口。</summary>
    private ConversationItem? ReadSelected(string channelNo, string senderId)
    {
        var row = _db.FindConversation(channelNo, senderId);
        return row is null ? null : AsItem(row);
    }

    /// <summary>
    /// 向上加载更早的一页：下一页把本页最小 seq 减 1 传进去，所以既不会重复也不会漏（DeviceStore 的口径）。
    /// 只翻本地；翻到 7 天窗口下沿（或库底）返回 false，调用方接着走 <see cref="FetchOlderAsync"/>。
    /// </summary>
    public bool LoadEarlier()
    {
        if (_selected is null || _window.Count == 0 || _localExhausted) return false;
        var from = Math.Min(_olderThanSeq, _window.Min(m => m.Seq) - 1);
        if (from < 1)
        {
            _localExhausted = true;
            return false;
        }

        var page = _db.MessagesPage(_selected.ChannelNo, _selected.SenderId, from, PageLimit);
        if (page.Count == 0)
        {
            _localExhausted = true;
            return false;
        }

        _olderThanSeq = from;
        var kept = ClipToWindow(page);
        if (kept.Count == 0) return false;
        _window = kept.Concat(_window).ToList();
        Raise();
        return true;
    }

    // ---- 7 天窗口与服务端补历史 ---------------------------------------------------------------------

    /// <summary>本地那一份被 7 天窗口裁掉的行不再重画；裁到过就说明下沿已经碰到。</summary>
    private List<MessageRow> ClipToWindow(IReadOnlyList<MessageRow> rows)
    {
        if (_windowFloor <= 0) return rows.ToList();
        var kept = rows.Where(m => m.CreatedAt >= _windowFloor).ToList();
        if (kept.Count < rows.Count) _localExhausted = true;
        return kept;
    }

    private void ResetHistoryWindow()
    {
        _historyGeneration++;
        _windowFloor = 0;
        _localExhausted = false;
        _olderHistory.Clear();
        _serverHasMore = null;
        _loadingOlder = false;
        _olderFailed = false;
    }

    /// <summary>屏上真正要画的那一列：服务端翻来的旧历史在前，本地窗口在后，两段拼起来才连贯。</summary>
    private IReadOnlyList<MessageRow> DisplayRows() =>
        _olderHistory.Count == 0 ? _window : _olderHistory.Concat(_window).ToList();

    /// <summary>本地已经到底、但服务端那边还有得翻时，滚到上沿就该去要下一页。</summary>
    public bool CanFetchOlder => _selected is not null && _fetchOlder is not null && _localExhausted
        && (_olderHistory.Count > 0 || _window.Count > 0) && _serverHasMore != false;

    public bool IsLoadingOlder => _loadingOlder;

    public bool OlderHistoryFailed => _olderFailed;

    /// <summary>
    /// 向服务端要一页更早的历史。游标取屏上最早一条的 seq（服务端按 seq &lt; before_seq 取），
    /// 拿回来的行只进 <see cref="_olderHistory"/>，一行都不落库——这是"历史数据滚动时请求服务端获取"的那一半。
    /// </summary>
    public async Task<bool> FetchOlderAsync(CancellationToken ct = default)
    {
        if (!CanFetchOlder || _loadingOlder) return false;
        var channelNo = _selected!.ChannelNo;
        var senderId = _selected.SenderId;
        var before = _olderHistory.Count > 0 ? _olderHistory[0].Seq : _window.Min(m => m.Seq);
        if (before <= 1)
        {
            _serverHasMore = false;
            return false;
        }

        var generation = _historyGeneration;
        _loadingOlder = true;
        _olderFailed = false;
        Raise();

        OlderHistoryPage? page;
        try
        {
            // 与 ExpandAsync 同一个理由：不跳线程。_olderHistory 只被这一条链和 UI 线程读写
            page = await _fetchOlder!(channelNo, senderId, before, ct);
        }
        catch (Exception)
        {
            // 断网/服务端拒绝都只是"上面那段历史这次没取回来"，时间线本身照常能看，重试就再点一次
            page = null;
        }

        // 等待期间换了会话（或关了）：这一页属于上一条会话线，既不能拼进来，也不能改这一屏的状态
        if (generation != _historyGeneration)
        {
            return false;
        }

        _loadingOlder = false;
        if (page is null)
        {
            _olderFailed = true;
            Raise();
            return false;
        }

        var known = new HashSet<string>(DisplayRows().Select(r => r.MsgId), StringComparer.Ordinal);
        var fresh = page.Rows.Where(r => !known.Contains(r.MsgId)).OrderBy(r => r.Seq).ToList();
        // 一页全是屏上已有的行：服务端已经没有更早的东西了，再问只会一轮轮空转
        _serverHasMore = fresh.Count > 0 && page.HasMore;
        _olderHistory.InsertRange(0, fresh);
        Raise();
        return fresh.Count > 0;
    }

    /// <summary>
    /// §7.3 会话行的那几项本机设置。它们和"置顶/静音"在服务端没有对应接口，所以只落本机库这一行——
    /// 与 Android 同一条口径（<c>conv_action_pin</c> / <c>conv_action_mute</c> 走的也是 DAO）。
    /// 会话行不在库里时（刚被清空）这三句都是废操作，直接返回。
    /// </summary>
    public void TogglePinned(string channelNo, string senderId) => Flip(channelNo, senderId, true, false);

    public void ToggleMuted(string channelNo, string senderId) => Flip(channelNo, senderId, false, true);

    private void Flip(string channelNo, string senderId, bool pinned, bool muted)
    {
        var row = _db.FindConversation(channelNo, senderId);
        if (row is null) return;
        _db.UpdateConversation(channelNo, senderId, pinned ? !row.Pinned : null,
            muted ? !row.Muted : null, null, null);
        if (_selected is { ChannelNo: var ch, SenderId: var sid } && ch == channelNo && sid == senderId)
            _selected = ReadSelected(channelNo, senderId);
        Raise();
    }

    /// <summary>
    /// §7.3「设头像」的本机那一半：选中的那张图要复制进应用目录而不是把资源管理器的路径存进库——
    /// 那个路径随时会变成" Downloads 里那张已经删掉的图"。文件名用 sender_id 的 sha256，
    /// 所以同一个人换头像就是覆盖写，不会在本机攒一抽屉历史。传 null 取消，会话行回到远端头像或首字占位。
    /// </summary>
    public void SetAvatar(string channelNo, string senderId, string? sourceFile)
    {
        string? stored = null;
        if (sourceFile is { Length: > 0 })
        {
            Directory.CreateDirectory(AvatarDirectory);
            var target = Path.Combine(AvatarDirectory, DeviceClient.AvatarTokenFor(senderId)
                + Path.GetExtension(sourceFile).ToLowerInvariant());
            File.Copy(sourceFile, target, true);
            stored = target;
        }

        _db.UpdateConversation(channelNo, senderId, null, null, null, stored ?? string.Empty);
        if (_selected is { ChannelNo: var ch, SenderId: var sid } && ch == channelNo && sid == senderId)
            _selected = ReadSelected(channelNo, senderId);
        Raise();
    }

    /// <summary>自定义头像的落点，与 pushbox.db 同层（<c>%LOCALAPPDATA%\PushBox\avatars</c>）。</summary>
    public static string AvatarDirectory => Path.Combine(IdentityStore.DefaultDirectory, "avatars");

    /// <summary>§7.3 的重命名：空串就是"取消自定义名"，落回服务端下发的那个发送者名。</summary>
    public void Rename(string channelNo, string senderId, string customName)
    {
        _db.UpdateConversation(channelNo, senderId, null, null, customName.Trim(), null);
        _selected = ReadSelected(channelNo, senderId) ?? _selected;
        Raise();
    }

    /// <summary>§9.3 那颗胶囊的文案，单复数在中文里只差一个数量。</summary>
    public static string NewBelowLabel(int count) => $"{count} 条新消息";

    /// <summary>
    /// §5.2 展开全文（Android 的 <c>message_fulltext</c> 那个按钮）。同一 id 在取回期间再点一次是废操作，
    /// 所以这里挡住；取回成功后库里那条换了正文、标记也清了，<see cref="RepullCurrent"/> 把新那一份读回来。
    /// 没有 <see cref="FulltextService"/>（用例里的窗口）时直接返回 false，那一行按钮就此不再响应。
    /// </summary>
    public async Task<bool> ExpandAsync(string msgId)
    {
        if (_fulltexts is null || !_expanding.Add(msgId)) return false;
        Raise();
        var fetched = false;
        try
        {
            // 不套 ConfigureAwait(false)：ExpandAsync 从 UI 线程进来（时间线按钮），_expanding.Add 也在
            // UI 线程——这里一跳走，finally 里的 Remove 就落在线程池上，HashSet 两边同时进出会竞态；
            // 后面的 RepullCurrent/Raise 也都在 UI 线程，续延本就不该让线程走开。
            fetched = await _fulltexts.FetchAsync(msgId);
        }
        catch (Exception e)
        {
            // 展开失败只是"这一条还是半截"，时间线照常能看：不弹错误条，只把这行按钮放回原样
            AppLog.FulltextRefused(e.GetType().Name);
        }
        finally
        {
            _expanding.Remove(msgId);
        }

        if (fetched) RepullCurrent();
        Raise();
        return fetched;
    }

    /// <summary>
    /// §9.3 的二次确认文案放在模型里（和 <see cref="NewBelowLabel"/> 同一个理由：
    /// 人话要能被用例钉住）。删一条那两行沿用 Android 的 delete_dialog_*；清空那两行必须改 Android 的措辞——
    /// 它写的是"服务端仍保留历史"，那是 Android 还没接 §5.2 清空接口的现状，PC 这一版是真会通知服务端的。
    /// </summary>
    public static string DeleteMessageQuestion => "删除这条消息？";

    public static string DeleteMessageDetail =>
        "本机立即隐藏该消息，并通知服务端落 tombstone 同步到其他设备；此操作不可撤销。";

    public static string ClearConversationQuestion(string displayName) => $"清空「{displayName}」？";

    public static string ClearConversationDetail =>
        "删除这条会话在本地与服务端的全部消息，手机与其他设备会一起消失，重新安装也不会再回放；"
        + "本条会话会从列表里移除，下一条消息到达时重新出现。此操作不可撤销。";

    /// <summary>
    /// 删一条消息（§8.4 W14）。两次于重画之间夹着一次网络往返，所以 <see cref="DeleteReporter"/> 的
    /// 回调里做乐观重画、返回后再做一次：前者让屏幕上那条立刻消失，后者把服务端失败之后的放回结果补上。
    /// 第二次 <see cref="RepullCurrent"/> 只在回滚时发，是因为成功那条路已经画过了，再广播一次只是多一次重绘。
    /// </summary>
    public async Task<DeleteResult> DeleteMessageAsync(string msgId)
    {
        var result = await _deletions.DeleteMessageAsync(msgId, RepullCurrent).ConfigureAwait(false);
        if (result.Outcome == DeleteOutcome.RolledBack) RepullCurrent();
        Raise();
        return result;
    }

    /// <summary>
    /// 清空一条会话。乐观那一刻右栏要退回"没有选中"（那条会话已经不在这台机器的列表里了），
    /// 所以传进去的回调按"是不是当前打开的那条"分流；回滚时会话行重新出现在左栏，右栏不用抢回来。
    /// </summary>
    public async Task<DeleteResult> ClearConversationAsync(string channelNo, string senderId)
    {
        var isOpen = _selected is not null && _selected.ChannelNo == channelNo && _selected.SenderId == senderId;
        var result = await _deletions.ClearConversationAsync(channelNo, senderId,
            () =>
            {
                // CloseConversation 自己会广播一次，这是乐观那一刻
                if (isOpen) CloseConversation();
            }).ConfigureAwait(false);
        // 回滚时放回的是整段历史，右栏不会自己找回来：会话重新出现在左栏，等用户再点一次。
        // 所以这里只需要 Raise 让列表重画，不需要 RepullCurrent——它读的那条会话本来就没打开着。
        Raise();
        return result;
    }

    /// <summary>
    /// 按库里的真值把当前会话那一批和那一行重取一遍。删除的两个时刻（乐观移除后、回滚后）共用它，
    /// 因为它们要的其实是同一件事——"屏幕照库里现在的样子画"。<see cref="Reload"/> 不能代替它：
    /// 那个方法是给"来了新消息"用的，会返回新出现条数并让胶囊计数，而这里少了几条是本机自己干的。
    /// 会话行不在库里（清空、或删掉了最后一条）就把右栏退回未选中，而不是留一个空标题的窗口。
    /// </summary>
    private void RepullCurrent()
    {
        if (_selected is null)
        {
            _window.Clear();
            ResetHistoryWindow();
            return;
        }

        _window = ClipToWindow(_db.MessagesPage(_selected.ChannelNo, _selected.SenderId, _windowBelow,
            Math.Max(PageLimit, _window.Count + PageLimit)).ToList());
        _selected = ReadSelected(_selected.ChannelNo, _selected.SenderId);
        if (_selected is null)
        {
            _windowBelow = long.MaxValue;
            _olderThanSeq = long.MaxValue;
            ResetHistoryWindow();
        }
    }

    /// <summary>输入即查：只碰本机库，一次网络都不发，所以离线也能查到自己缓存过的内容。</summary>
    public void SearchLocal(string term)
    {
        SearchTerm = term?.Trim() ?? string.Empty;
        if (SearchTerm.Length == 0)
        {
            IsSearching = false;
            _results = new List<SearchItem>();
            SearchError = null;
            Raise();
            return;
        }
        IsSearching = true;
        _results = _search.LocalHits(SearchTerm, ScopeChannel(), ScopeSender()).Select(h => AsItem(h, false)).ToList();
        Raise();
    }

    /// <summary>
    /// 回车（Android 那边是 300ms 防抖后自动发）：本地那段立刻有，服务端那段等它回来。
    /// </summary>
    public async Task SearchAsync(string term, CancellationToken ct = default)
    {
        SearchLocal(term);
        if (SearchTerm.Length == 0) return;
        var set = await _search.SearchAsync(SearchTerm, ScopeChannel(), ScopeSender(), ct: ct)
            .ConfigureAwait(false);
        _results = set.Local.Select(h => AsItem(h, false)).Concat(set.Server.Select(h => AsItem(h, true))).ToList();
        SearchError = set.Error;
        Raise();
    }

    public void ExitSearch()
    {
        // 压根没查过就没什么可退的：点通知进会话那条路每次都要先走这一句，
        // 白广播一次就等于把上一屏白画一遍
        if (SearchTerm.Length == 0 && !IsSearching && SearchError is null && _results.Count == 0) return;
        SearchTerm = string.Empty;
        IsSearching = false;
        SearchError = null;
        _results = new List<SearchItem>();
        Raise();
    }

    /// <summary>同步引擎的状态翻译成顶栏那一行话。菜单只有 60px 宽，一行字就够——
    /// 原来那句"离线，正在重连（socket 断了）"会把这一栏撑成一堵字墙，
    /// 所以正文只留两字的判断，原因挪到 <see cref="StateDetail"/> 的悬停提示里。</summary>
    /// <summary>健康时左栏只留一颗状态点：那一行"在线"每次扫过都是零信息量。
    /// 连接中/离线/异常才占用文字位，原因仍可悬停查看。</summary>
    public static bool ShowsStateText(SyncState state) => state is not SyncState.Online;

    public static string DescribeState(SyncState state) => state switch
    {
        SyncState.Online => "在线",
        SyncState.Connecting => "连接中",
        SyncState.Idle => "未连接",
        SyncState.Offline => "离线",
        SyncState.Blocked => "异常",
        _ => "未连接"
    };

    /// <summary>悬停才看见的那半句：断开的原因原文照出（"socket 断了"、"服务端身份对不上"），
    /// 网络断开还带上下一次要等多久——<see cref="SyncState.Offline.RetryIn"/> 除了这里没人读，
    /// 不给它一个出口就等于把"还要等多久"这条诊断整个丢掉。其余状态没有额外可说的，就退回正文。</summary>
    public static string StateDetail(SyncState state) => state switch
    {
        SyncState.Offline { Reason.Length: > 0 } o =>
            $"离线（{o.Reason}，{(int)Math.Ceiling(o.RetryIn.TotalSeconds)} 秒后重连）",
        SyncState.Blocked { Reason.Length: > 0 } b => $"异常（{b.Reason}）",
        _ => DescribeState(state)
    };

    public DeviceIdentity Identity() => _identities.Load();

    /// <summary>顶栏那颗点与那两个字用的颜色 token：在线绿、连接中蓝、断链橙、要人处理的红、还没启动灰。
    /// 四种状态靠颜色一眼分开，比靠读字快——用户扫一眼左下角就知道该不该管。</summary>
    public static string StateToken(SyncState state) => state switch
    {
        SyncState.Online => "Accent",
        SyncState.Connecting => "State.Connecting",
        SyncState.Offline => "State.Offline",
        SyncState.Blocked => "Level.Error",
        _ => "Fg.Secondary"
    };

    private string? ScopeChannel() => SearchInsideConversation ? _selected?.ChannelNo : null;
    private string? ScopeSender() => SearchInsideConversation ? _selected?.SenderId : null;

    private static ConversationItem AsItem(ConversationRow row) =>
        new(row.ChannelNo, row.SenderId, row.DisplayName, row.LastSummary, row.LastMsgAt,
            row.UnreadCount, row.Pinned, row.Muted, row.LastLevel, row.LastReadSeq, row.AvatarPath);

    private static SearchItem AsItem(SearchHit hit, bool fromServer) =>
        new(hit.Id, hit.ChannelNo, hit.SenderId, hit.SenderName ?? hit.SenderId,
            string.IsNullOrWhiteSpace(hit.Title) ? hit.Snippet : hit.Title + " " + hit.Snippet,
            hit.CreatedAt, fromServer);

    /// <summary>
    /// 时间线 = 消息 + 日期分节头。分节触发只看"与上一条是否同一天"，与 Android 一致。
    /// </summary>
    public IReadOnlyList<TimelineItem> BuildTimeline(IReadOnlyList<MessageRow> rows) =>
        BuildTimeline(rows, _selected);

    /// <summary>
    /// 同一份映射，但"这一屏属于哪条会话线"由参数给。<see cref="PeekTimeline"/> 铺的是<b>别的</b>会话，
    /// 读的是 <see cref="_selected"/> 的话，每条消息挂上的发送者名与头像 token 就是当前那一条的——
    /// 那条 record 于是和真点开时的键对不上，预热建的树接不上，屏幕上照样卡。
    /// </summary>
    private IReadOnlyList<TimelineItem> BuildTimeline(IReadOnlyList<MessageRow> rows, ConversationItem? context)
    {
        var items = new List<TimelineItem>(rows.Count * 2);
        var cache = context is null ? null : BucketFor(context);
        string? previousDay = null;
        long? previousTime = null;
        // 发送者名与头像 token 只跟这条会话线有关：以前每条消息都拿 sender_id 做一次 sha256
        var senderName = context?.DisplayName;
        var avatarToken = context is not null ? DeviceClient.AvatarTokenFor(context.SenderId) : null;
        foreach (var m in rows)
        {
            var day = TimeFormat.DayKey(m.CreatedAt);
            if (day != previousDay)
            {
                var label = TimeFormat.DateLabel(m.CreatedAt);
                if (!_dividers.TryGetValue(label, out var divider))
                    _dividers[label] = divider = new DateDivider(label);
                items.Add(divider);
            }
            previousDay = day;

            // 时间智能分组：5分钟内的连续消息只显示一次时间戳
            var showTimestamp = previousTime == null || 
                (m.CreatedAt - previousTime.Value) > 5 * 60 * 1000L ||
                day != TimeFormat.DayKey(previousTime.Value);
            previousTime = m.CreatedAt;

            // body ?: summary ?: title 三选一：Android 也是三选一，同一条消息两端才会显示同一段文字
            // §9.2 对齐 Android MessageBubble：带上发送者名称与头像 token（从当前会话取）
            var text = m.Body ?? m.Summary ?? m.Title ?? string.Empty;
            var expanding = _expanding.Contains(m.MsgId);
            var typeLabel = TimeFormat.TypeLabel(m.MsgType);
            if (cache is not null && cache.TryGetValue(m.MsgId, out var reused)
                && Unchanged(reused, m, text, typeLabel, senderName, avatarToken, showTimestamp, expanding))
            {
                items.Add(reused);
                continue;
            }

            var item = new MessageItem(m.MsgId, m.Seq, m.ChannelNo, m.SenderId,
                text, m.Level, typeLabel, m.CreatedAt, m.MediaCount, m.MediaStatus, m.LinkUrl,
                m.Truncated, expanding, senderName, avatarToken, showTimestamp, m.MediaW, m.MediaH);
            if (cache is not null) cache[m.MsgId] = item;
            items.Add(item);
        }

        // 长期开着一条会话时，滚出窗口的行会留在桶里：超出口径就按这一轮真正铺过的键清一次
        if (cache is not null && cache.Count > PageLimit * 4)
        {
            var live = new HashSet<string>(items.OfType<MessageItem>().Select(i => i.MsgId), StringComparer.Ordinal);
            foreach (var stale in cache.Keys.Where(k => !live.Contains(k)).ToList()) cache.Remove(stale);
        }
        return items;
    }

    /// <summary>当前会话线的行缓存，按最近使用排；超出四桶就把最久没铺的整桶扔掉。</summary>
    private Dictionary<string, MessageItem> BucketFor(ConversationItem context)
    {
        var key = (context.ChannelNo, context.SenderId);
        if (_timelineBuckets.TryGetValue(key, out var cache))
        {
            _timelineBucketOrder.Remove(key);
            _timelineBucketOrder.Add(key);
            return cache;
        }

        if (_timelineBuckets.Count >= RememberedTimelineBuckets)
        {
            var oldest = _timelineBucketOrder[0];
            _timelineBucketOrder.RemoveAt(0);
            _timelineBuckets.Remove(oldest);
        }

        cache = new Dictionary<string, MessageItem>(StringComparer.Ordinal);
        _timelineBuckets[key] = cache;
        _timelineBucketOrder.Add(key);
        return cache;
    }

    /// <summary>这一行要写的每个字段都与上一轮相同，才值得复用那个 record。</summary>
    private static bool Unchanged(MessageItem old, MessageRow m, string text, string? typeLabel,
        string? senderName, string? avatarToken, bool showTimestamp, bool expanding) =>
        old.Seq == m.Seq && old.ChannelNo == m.ChannelNo && old.SenderId == m.SenderId
        && old.Text == text && old.Level == m.Level && old.MsgTypeLabel == typeLabel
        && old.CreatedAt == m.CreatedAt && old.MediaCount == m.MediaCount
        && old.MediaStatus == m.MediaStatus && old.LinkUrl == m.LinkUrl
        && old.Truncated == m.Truncated && old.Expanding == expanding
        && old.SenderName == senderName && old.SenderAvatarToken == avatarToken
        && old.ShowTimestamp == showTimestamp && old.MediaW == m.MediaW && old.MediaH == m.MediaH;

    private void Raise() => Changed?.Invoke();
}
