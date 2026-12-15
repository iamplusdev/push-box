using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.Linq;
using System.Threading;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using PushBox.Windows.Controls;
using PushBox.Windows.Data;
using PushBox.Windows.Logging;
using PushBox.Windows.Media;
using PushBox.Windows.Net;
using PushBox.Windows.Peer;
using PushBox.Windows.Sync;
using PushBox.Windows.Themes;
using PushBox.Windows.Update;

namespace PushBox.Windows.Views;

/// <summary>
/// §8.1/§8.4 W12 的主窗口。这里只做三件事：把 <see cref="MainModel"/> 的判定搬上控件、
/// 把控件上的动作交回模型、把模型和引擎的"变了"通知转成一次重画。
/// 任何"该显示什么"的判定都不写在这一页——它们都在 <see cref="MainModel"/>，能被普通用例断言。
/// </summary>
public partial class MainWindow : Window
{
    private readonly MainModel _model;
    private readonly MediaLoader _media;
    private readonly SyncEngine? _engine;
    private readonly DeviceStore _db;
    private readonly IdentityStore _identities;
    private readonly PeerTransferService? _peer;
    private DeviceChatPanel? _devicePanel;

    /// <summary>7 天窗口上沿之后向服务端要旧历史的通道；用例的窗口不给它，那一路就自然不出现。</summary>
    private readonly DeviceClient? _client;

    /// <summary>服务端那一路正在取：滚到顶会反复报 ScrollChanged，不能一次接一次地发请求。</summary>
    private bool _fetchingOlder;

    private DeviceIdentity? _identity;
    private MarkdownStyle? _style;

    /// <summary>重画会话列表时会把选中项设回去，那一下不是用户点的，不能再触发一次"打开会话"。</summary>
    private bool _applyingSelection;

    /// <summary>时间线是不是停在底部：只有停在底部才有"来新消息就跟到底"的语义，正在翻历史时不该被拽走。</summary>
    private bool _stuckToBottom = true;

    /// <summary>刚往上翻出一页历史、这一屏还在重新摆位：这时候的偏移和"贴不贴底"都作不得数。</summary>
    private bool _holding;

    /// <summary>这一屏的首次布局已经落到底了。落底之前不许按"到顶了"翻页——
    /// 虚拟化面板刚开始排的时候偏移还在 0，那不是用户在翻历史，是这一屏还没摆好。</summary>
    private bool _timelineSettled;

    /// <summary>没贴在底部时落进来的新消息数（§9.3 的胶囊），回到底部就清零。</summary>
    private int _newBelow;

    /// <summary>这一屏画的时候筛的是哪一天（null = 没筛）：跟模型对不上就说明筛子换了，要落底。</summary>
    private string? _paintedFilterDay;

    /// <summary>时间线那一份行数据（<see cref="SyncTimeline"/> 往后补的就是它）。</summary>
    private ObservableCollection<TimelineItem>? _rows;

    /// <summary>这一份行数据是给哪条会话排的。换会话要整份换掉，不能靠头尾比对去猜——
    /// 两条会话的日期头是同一个值，头部能比中一个 <see cref="DateDivider"/>，之后就走进逐条删的老路。</summary>
    private (string ChannelNo, string SenderId)? _syncedTo;

    /// <summary>行模板那一份配置。换主题才会换（<see cref="ConfigFor"/>）。</summary>
    private TimelineConfig? _rowConfig;

    /// <summary>一次空闲拍最多铺几棵。一棵"建树 + 量"约 8 ms，四棵是 30 ms 上下：
    /// <see cref="DispatcherPriority.SystemIdle"/> 只在输入队列空的时候敲门，可一旦敲开就拦不住中途进来的输入，
    /// 所以每一拍都要短。</summary>
    private const int PrewarmBatch = 4;

    /// <summary>下一条要预热的会话线（左栏最靠前的那几条，正在看的那条不在里面）。</summary>
    private readonly List<(string ChannelNo, string SenderId)> _prewarmQueue = new();

    /// <summary>铺过的会话。预热出来的树是<b>量过</b>的：点进去那一拍面板只要生成容器，
    /// 建树和排版那两趟已经在空闲里走过了（实测一屏 13 条：冷开 120–200 ms，铺过之后 40 ms 上下）。</summary>
    private readonly HashSet<(string ChannelNo, string SenderId)> _prewarmed = new();

    /// <summary>记着 <see cref="_prewarmed"/> 是为哪一份配置铺的：换主题就是另一个缓存，旧的那张账要作废。</summary>
    private TimelineConfig? _prewarmConfig;

    private DispatcherOperation? _prewarmOp;

    /// <summary>当前正在铺的那一条会话：行、已经铺到第几条（从尾部往前）、累计高度。</summary>
    private IReadOnlyList<TimelineItem>? _prewarmItems;

    private int _prewarmFrom;
    private double _prewarmHeight;

    /// <summary>会话列表那一栏的行（<see cref="SyncConversations"/> 原地改的就是它）。
    /// 实例不换、通知不发，那一行就不会重新生成容器。</summary>
    private ObservableCollection<ConversationItem>? _convRows;

    /// <summary>会话列表那一栏的宽度。默认 260，用户拖过手柄之后记住拖到的值——
    /// <see cref="ApplyPaneWidth"/> 每次窗口尺寸变化都会重摆列宽，不回记就会把用户拖的宽度抹掉。</summary>
    private double _listWidth = MainModel.ListDefaultWidth;

    /// <summary>托盘那一行的未读角标：上一轮重画算出来的那一份，和左栏画的是同一个数。
    /// 角标本该跟着屏幕走，而且省下同一轮里的第二趟会话表查询（-1 = 一次都还没画过，现取）。</summary>
    private int _trayUnread = -1;

    /// <summary>这一轮重画里会话列表那一趟查询的花费（<see cref="Refresh"/> 记账，
    /// <see cref="OpenAndSnap"/> 在点击那一拍开头清零）。四个数只在同一次派发周期里配对使用，
    /// 非点击的重画把它们算成什么不要紧——下一次点击会先清零。</summary>
    private long _switchListMs;

    /// <summary>建行的花费：行数据、行配置、换上去的那一份集合（<see cref="RenderTimeline"/> 记账）。</summary>
    private long _switchBuildMs;

    /// <summary>量底那几趟 <c>UpdateLayout</c> 的花费（<see cref="SyncTimeline"/> 记账）。
    /// 它和建行必须分开看：一个是"每条消息要花多少功夫才成为一行"，另一个是"面板为找到底量了几遍"。</summary>
    private long _switchMeasureMs;

    public MainWindow(DeviceStore db, IdentityStore identities, ReadReporter reporter,
        DeleteReporter deletions, MediaLoader media, SyncEngine? engine = null,
        WindowGeometry? restore = null, DeviceClient? client = null,
        Action<string, string>? onConversationRead = null, PeerTransferService? peer = null)
    {
        InitializeComponent();
        TitleBarTheme.Follow(this);
        RailVersion.Text = "v" + UpdateClient.CurrentVersion();
        ApplyGeometry(restore);
        _client = client;
        _db = db;
        _identities = identities;
        _peer = peer;
        _model = new MainModel(db, identities, reporter, deletions,
            new FulltextService(db, identities),
            client is null ? null : FetchOlderFromServer,
            onConversationRead);
        Prompt = AskForText;
        PickImageFile = PickImageFromDisk;
        Confirm = (question, detail) => ConfirmWindow.Ask(this, question, detail);
        _media = media;
        _engine = engine;
        // 头像这一格自己取字节，所以取字节的这条路要在窗口装配时接上（只有窗口有 MediaLoader 和身份）
        AvatarBox.Loader = token => _media.AvatarAsync(Identity(), token);
        // 服务端覆盖写了某个头像之后，画着同一个 token 的格子要重取一次：缓存已经作废，重画就会取到新的
        _media.AvatarInvalidated += AvatarBox.Invalidate;
        // 拖完才记账：拖动过程中列宽是连续变的，每一下都写会让 ApplyPaneWidth 和手柄互相抢
        ListSplitter.DragCompleted += (_, _) =>
        {
            if (Body.ColumnDefinitions[1].Width.IsAbsolute)
                _listWidth = Body.ColumnDefinitions[1].Width.Value;
        };
        // 订阅在**构造时**接上，而不是等 OnContentRendered：开机自启那一轮主窗一次都不 Show，
        // 而托盘要读的未读数、连接状态，以及"引擎每落一条就重画"都挂在这里。
        // 放在渲染回调里等于把"后台启动能不能收消息"寄托在"装配层别忘了补一次"上
        Wire();
    }

    /// <summary>关窗（含"收到托盘"那次被取消的关窗）前把当前几何交出去，由装配层落盘。</summary>
    public event Action<WindowGeometry>? GeometryChanged;

    /// <summary>
    /// 尺寸与位置：记过就恢复，没记过就把默认值按工作区夹一次。恢复值也要再夹一遍——
    /// 上次那块显示器可能已经拔了（见 <see cref="WindowPlacement.Restore"/>）。
    /// </summary>
    private void ApplyGeometry(WindowGeometry? restore)
    {
        var work = SystemParameters.WorkArea;
        var screen = new Rect(SystemParameters.VirtualScreenLeft, SystemParameters.VirtualScreenTop,
            SystemParameters.VirtualScreenWidth, SystemParameters.VirtualScreenHeight);
        if (restore is { } saved)
        {
            var placed = WindowPlacement.Restore(saved, work, screen, MinWidth, MinHeight);
            Width = placed.Width;
            Height = placed.Height;
            Left = placed.Left;
            Top = placed.Top;
            _listWidth = saved.ListWidth;
            if (saved.Maximized) WindowState = WindowState.Maximized;
            return;
        }

        // 写死的 1080×680 在 1366×768@150% 上比工作区还大（可见区约 910×512），开窗就把内容推到屏幕外。
        // 只在启动时夹一次：之后用户自己拖大/最大化都按他的来
        Width = MainModel.FitToWorkArea(Width, work.Width);
        Height = MainModel.FitToWorkArea(Height, work.Height);
    }

    /// <summary>
    /// 交出去的那一份。最大化时 <c>Width</c>/<c>Height</c> 报的是最大化之后的尺寸，
    /// 那要按 <see cref="Window.RestoreBounds"/> 记，否则下次还原会还原成一屏铺满的大小。
    /// </summary>
    private WindowGeometry CurrentGeometry()
    {
        var bounds = RestoreBounds;
        if (bounds.IsEmpty || bounds.Width <= 0 || bounds.Height <= 0)
            bounds = new Rect(Left, Top, Width, Height);
        return new WindowGeometry(bounds.Left, bounds.Top, bounds.Width, bounds.Height, _listWidth,
            WindowState == WindowState.Maximized);
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        // 先让装配层决定这次是"收到托盘"还是真退出，再记账：两种走法都该记住用户拖过的位置
        GeometryChanged?.Invoke(CurrentGeometry());
    }

    /// <summary>
    /// 二次确认的落点（§9.3）。做成可替换的委托而不是直接开窗：用例要能钉住
    /// "问的是哪两行话、取消的时候一条都不许动"，而模态框会把测试线程挂在等人点上。
    /// 默认实现是跟主题的 <see cref="ConfirmWindow"/>（系统 MessageBox 在深色档下是一块白弹层）。
    /// </summary>
    public Func<string, string, bool> Confirm { get; set; }

    /// <summary>
    /// 要一个字进来的那类动作（§7.3 的重命名）问的那一句。返回 null 就是"取消"，空串是有意义的答复
    /// （"把自定义名清掉，落回服务端下发的那个名字"），所以这两件事不能合并成一个返回值。
    /// 与 <see cref="Confirm"/> 同一个理由做成可替换的委托：用例钉的是"问了什么、取消时动不动库"。
    /// </summary>
    public Func<string, string, string?> Prompt { get; set; }

    /// <summary>§7.3「设头像」的文件选择。与上面两条同一个理由做成委托：用例不给它一个真的文件就不会动库。</summary>
    public Func<string?> PickImageFile { get; set; }

    private string? AskForText(string title, string current) => PromptDialog.Show(this, title, current);

    private string? PickImageFromDisk()
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "选一张头像",
            Filter = "图片|*.png;*.jpg;*.jpeg;*.gif|所有文件|*.*"
        };
        return dialog.ShowDialog(this) == true ? dialog.FileName : null;
    }

    /// <summary>取字节要签名，签名要身份；身份到第一次真的取图时才读盘（没图的会话不该碰 DPAPI）。</summary>
    private DeviceIdentity Identity() => _identity ??= _model.Identity();

    // 给测试用的只读视图（与 FirstLaunchWindow 同一手法）：XAML 写坏——x:Name 对不上、
    // 面板初始状态不对、模板没挂上——要能在 dotnet test 里被抓住，而不是等人去点。
    public Visibility ConversationListProbe => ConversationList.Visibility;

    /// <summary>空态那一块现在说的是哪一句、底下那颗按钮指向哪——三态最容易出错的就是"抄错了模型"。</summary>
    public string ConversationEmptyTitleProbe => ConversationEmptyTitle.Text;

    public MainModel.EmptyAction ConversationEmptyActionProbe =>
        ConversationEmptyButton.Tag is MainModel.EmptyAction action ? action : MainModel.EmptyAction.None;

    public Visibility ConversationEmptyButtonProbe => ConversationEmptyButton.Visibility;

    public Visibility TimelineEmptyProbe => TimelineEmpty.Visibility;

    public string TimelineEmptyTitleProbe => TimelineEmptyTitle.Text;

    public Visibility TimelineRetryProbe => TimelineRetryButton.Visibility;

    /// <summary>这一屏时间线里一共多少条（消息 + 日期分隔）。</summary>
    public int TimelineItemCountProbe => Timeline.Items.Count;

    /// <summary>
    /// 面板真正生成出来的行数：虚拟化生效时它只跟视口有关、不跟总数走。
    /// 未生成的那一头 <see cref="ItemContainerGenerator.ContainerFromIndex"/> 给 null，是外面唯一看得见的判据。
    /// </summary>
    public int TimelineRealizedProbe
    {
        get
        {
            var realized = 0;
            for (var i = 0; i < Timeline.Items.Count; i++)
            {
                if (Timeline.ItemContainerGenerator.ContainerFromIndex(i) is not null) realized++;
            }

            return realized;
        }
    }

    /// <summary>离底还有多远（像素）：0 表示正贴着最新一条。</summary>
    public double TimelineFromBottomProbe => TimelineScroll is { } scroller
        ? scroller.ScrollableHeight - scroller.VerticalOffset
        : 0;

    /// <summary>
    /// 可视树里一共几行（<see cref="TimelineRow"/>）。行是模板按需建的，所以这个数只跟视口走；
    /// 它要是跟着条目总数走，说明"建控件"又回到了换数据的那一趟里。
    /// </summary>
    public int TimelineBuiltProbe => CountRows(Timeline);

    /// <summary>
    /// 预热队里还剩几条没铺完。用例拿它断"这一趟真能走完"：铺满一屏就算这一条完了，
    /// 而"还没铺完就不停地重新排同一拍"那一种卡法，在这个数上立刻现形（它再也下不到 0）。
    /// </summary>
    public int PrewarmPendingProbe => _prewarmQueue.Count;

    private static int CountRows(DependencyObject root)
    {
        var count = root is TimelineRow ? 1 : 0;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
            count += CountRows(VisualTreeHelper.GetChild(root, i));
        return count;
    }

    /// <summary>时间线背后那一份行数据。重画时整份换掉的话这个实例会换一个——
    /// 面板收到的是 Reset，滚动位置、拖选、已经取到的图跟着一起没。</summary>
    public object? TimelineSourceProbe => Timeline.ItemsSource;

    public Visibility NoConversationProbe => NoConversationBar.Visibility;
    public Visibility BackButtonProbe => BackButton.Visibility;
    public Visibility StatusDotProbe => StatusDot.Visibility;
    public bool HasRowTemplate => ConversationList.ItemTemplate is not null;

    /// <summary>选中态那套样式没挂上时，列表会退成系统蓝高亮——深色 token 下它把会话名压得看不见。</summary>
    public bool HasRowContainerStyle => ConversationList.ItemContainerStyle is not null;

    /// <summary>会话列表真正生成出来的行数：视口外的行在虚拟化下没有容器，行菜单也就无从谈起。</summary>
    public int RowRealizedProbe
    {
        get
        {
            var realized = 0;
            for (var i = 0; i < ConversationList.Items.Count; i++)
            {
                if (ConversationList.ItemContainerGenerator.ContainerFromIndex(i) is not null) realized++;
            }

            return realized;
        }
    }

    /// <summary>§9.3 那颗"新消息"胶囊：只有用户没贴在底部时才可能出现，所以它和滚动位置是一对。</summary>
    public Visibility NewBelowProbe => NewBelow.Visibility;
    public string NewBelowTextProbe => NewBelowText.Text;

    /// <summary>日期筛选那三样：按钮（开着会话才有）、胶囊（筛着才有）与胶囊上那句话。</summary>
    public Visibility DateFilterButtonProbe => DateFilterButton.Visibility;
    public Visibility DateFilterChipProbe => DateFilterChip.Visibility;
    public string DateFilterChipTextProbe => DateFilterChipText.Text;

    /// <summary>点通知之后到底落在了哪条会话上——这条只有把窗口对象建出来才看得见。</summary>
    public Views.ConversationItem? SelectedConversationProbe => _model.Selected;

    /// <summary>W14 的回滚提示条：删除没成才说话，平时收起（§9.3 的行内口径，不是 Toast）。</summary>
    public Visibility NoticeProbe => NoticeBar.Visibility;

    public string NoticeTextProbe => NoticeText.Text;

    /// <summary>提示条这一句是"操作没成"还是"这次没取到"：两种含义不该都穿红色。</summary>
    public string NoticeToneProbe => _noticeTone;

    private string _noticeTone = "none";

    /// <summary>会话行那套右键菜单（§7.3 四项 + W14 的清空）是模板里的东西，只有把 DataTemplate 真加载一次才看得见。
    /// 认的是 <c>Tag</c> 而不是 Header：置顶/免打扰那两行的字会随这一行的现状态改写，Tag 才是稳定的。</summary>
    public IReadOnlyList<string> RowMenuTags => (ConversationList.ItemTemplate?.LoadContent() as FrameworkElement)?
        .ContextMenu?.Items.OfType<MenuItem>().Select(entry => entry.Tag as string ?? string.Empty).ToList()
        ?? new List<string>();

    // ---- 删除与清空（W14）---------------------------------------------------------------------------

    /// <summary>
    /// 气泡右键「删除这条消息」走这一条：确认 → 模型的乐观删除 + 上报 → 只有回滚才说话。
    /// 这里<b>不</b>套 <c>ConfigureAwait(false)</c>：续延要回 UI 线程动提示条，而模型那次回调
    /// （乐观那一刻的重画）是在当前线程上被同步调起的，两端都得留在有 Dispatcher 的那一侧。
    /// </summary>
    public async Task DeleteMessageFromUiAsync(string msgId)
    {
        if (!Confirm(MainModel.DeleteMessageQuestion, MainModel.DeleteMessageDetail)) return;
        var result = await _model.DeleteMessageAsync(msgId);
        ShowNotice(result.Notice);
    }

    /// <summary>
    /// 会话行右键「清空聊天记录」。会话名从那条行上拿，而不是回库裡查——点了哪一行就清空哪一条，
    /// 中间就算被别的帧改过名字，确认框里说的也还是用户眼前看到的那个。
    /// </summary>
    public async Task ClearConversationFromUiAsync(string channelNo, string senderId, string displayName)
    {
        if (!Confirm(MainModel.ClearConversationQuestion(displayName), MainModel.ClearConversationDetail)) return;
        var result = await _model.ClearConversationAsync(channelNo, senderId);
        ShowNotice(result.Notice);
    }

    private enum NoticeTone
    {
        Error,
        Warning
    }

    /// <summary>
    /// 成功的两种结局都不说话：屏幕上那条没了就是交代。空串就是"把这行收起来"。
    /// 红色只留给"你那一下没成"（删除回滚）；取图失败这类"这次没取到"用警示橙，
    /// 免得一句可以重试的话看起来像把东西弄坏了。
    /// </summary>
    private void ShowNotice(string? message, NoticeTone tone = NoticeTone.Error)
    {
        NoticeBar.Visibility = string.IsNullOrEmpty(message) ? Visibility.Collapsed : Visibility.Visible;
        NoticeText.Text = message ?? string.Empty;
        _noticeTone = string.IsNullOrEmpty(message) ? "none" : tone == NoticeTone.Warning ? "warning" : "error";
        // 资源引用而不是 FindResource：用例里没有 App 资源字典（与 XAML 的 DynamicResource 同一条路）
        NoticeText.SetResourceReference(TextBlock.ForegroundProperty,
            tone == NoticeTone.Warning ? "Level.Warning" : "Level.Error");
    }

    private void OnNoticeDismissed(object sender, MouseButtonEventArgs e) => ShowNotice(null);

    /// <summary>
    /// 会话行 hover 露出的「更多」：把整行那份右键菜单在按钮下方摊开。
    /// 菜单挂在模板根节点上，所以先沿可视树找回持有 <see cref="ContextMenu"/> 的那一层；
    /// 菜单项的动作不在这里做，右键与这个入口共用同一套回调。
    /// </summary>
    private void OnConversationMoreClick(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if (sender is not FrameworkElement origin) return;
        ContextMenu? menu = null;
        DependencyObject? node = origin;
        while (node is not null)
        {
            if (node is FrameworkElement holder && holder.ContextMenu is { } candidate)
            {
                menu = candidate;
                break;
            }
            node = VisualTreeHelper.GetParent(node);
        }
        if (menu is null || node is not UIElement target) return;
        menu.PlacementTarget = target;
        menu.Placement = PlacementMode.Bottom;
        menu.IsOpen = true;
    }

    /// <summary>提示条右边那颗 ×：整条也能点，但键盘用户只有这一颗按得到。</summary>
    private void OnNoticeClosed(object sender, RoutedEventArgs e) => ShowNotice(null);

    /// <summary>
    /// 右键菜单挂在模板里，所以点击回调收到的只是 <see cref="MenuItem"/>：先把那一行的数据对象找回来。
    /// <c>DataContext</c> 和 <c>PlacementTarget.DataContext</c> 两条都试——ContextMenu 住在弹出树上，
    /// 它的数据上下文是从放置目标继承来的，两处都认一次就不必赌 WPF 的版本行为。
    /// </summary>
    private void OnClearConversation(object sender, RoutedEventArgs e)
    {
        var row = RowOf(sender);
        if (row is null || row.IsDevice) return;
        _ = ClearConversationFromUiAsync(row.ChannelNo, row.SenderId, row.DisplayName);
    }

    /// <summary>
    /// §7.3 的三项本机设置走的是同一个"找到我右键点的那一行"的前奏，所以菜单项只把那一行交出来：
    /// 置顶/免打扰是翻一下现状态，重命名要先问一句新名字。
    /// </summary>
    private void OnTogglePin(object sender, RoutedEventArgs e)
    {
        var row = RowOf(sender);
        if (row is null || row.IsDevice) return;
        _model.TogglePinned(row.ChannelNo, row.SenderId);
    }

    private void OnToggleMute(object sender, RoutedEventArgs e)
    {
        var row = RowOf(sender);
        if (row is null || row.IsDevice) return;
        _model.ToggleMuted(row.ChannelNo, row.SenderId);
    }

    private void OnRenameConversation(object sender, RoutedEventArgs e)
    {
        var row = RowOf(sender);
        if (row is null || row.IsDevice) return;
        var next = Prompt("重命名这条会话", row.DisplayName);
        if (next == null) return;
        _model.Rename(row.ChannelNo, row.SenderId, next);
    }

    /// <summary>§7.3「设头像」：选了图就复制进应用目录，没选（取消）就什么都不动。</summary>
    private void OnSetAvatar(object sender, RoutedEventArgs e)
    {
        var row = RowOf(sender);
        if (row is null || row.IsDevice) return;
        var file = PickImageFile();
        if (file is not { Length: > 0 }) return;
        _model.SetAvatar(row.ChannelNo, row.SenderId, file);
    }

    /// <summary>置顶/免打扰那两行的字要跟着这一行的现状态走（Android 的 conv_action_pin / _unpin 同一张表）。</summary>
    private void OnConversationMenuOpening(object sender, RoutedEventArgs e)
    {
        if (sender is not ContextMenu menu) return;
        var row = menu.PlacementTarget is FrameworkElement target
            ? target.DataContext as ConversationItem
            : null;
        if (menu.Tag is MenuItem extra) menu.Items.Remove(extra);
        if (row is { IsDevice: true })
        {
            foreach (var item in menu.Items)
                if (item is UIElement entry) entry.Visibility = Visibility.Collapsed;
            var remove = new MenuItem { Header = "移除会话", Tag = "remove-device" };
            remove.Click += (_, _) => _model.RemoveDeviceConversation(row.SenderId);
            menu.Items.Add(remove);
            menu.Tag = remove;
            return;
        }
        menu.Tag = null;
        foreach (var entry in menu.Items.OfType<MenuItem>())
        {
            entry.Visibility = Visibility.Visible;
            if (row is null) continue;
            entry.Header = (entry.Tag as string) switch
            {
                "pin" => row.Pinned ? "取消置顶" : "置顶",
                "mute" => row.Muted ? "取消免打扰" : "免打扰",
                _ => entry.Header
            };
        }
        foreach (var item in menu.Items)
            if (item is UIElement entry) entry.Visibility = Visibility.Visible;
    }

    /// <summary>顶栏那颗齿轮：设置窗由装配层开（主窗不认识设置窗，正如它不认识托盘）。</summary>
    private void OnOpenSettings(object sender, RoutedEventArgs e) => SettingsRequested?.Invoke();

    /// <summary>未选中会话那一栏的"新建或加入频道"：直达设置窗的频道页，而不是让人自己去翻。</summary>
    private void OnChannelsFromEmpty(object sender, RoutedEventArgs e) => ChannelsRequested?.Invoke();

    /// <summary>
    /// 列表空态底下那一颗：三态里有话可做的只有两颗——"没取回来"重试回放，"确实没有"去建频道。
    /// 走哪条看模型这一轮给的 <see cref="MainModel.EmptyAction"/>，窗口不自己猜。
    /// </summary>
    private void OnConversationEmptyAction(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: MainModel.EmptyAction.Retry })
        {
            RestoreRequested?.Invoke();
            return;
        }

        ChannelsRequested?.Invoke();
    }

    /// <summary>对话区那半的重试：引擎归装配层，这里只把话交出去。</summary>
    private void OnTimelineRetry(object sender, RoutedEventArgs e) => RestoreRequested?.Invoke();

    /// <summary>
    /// 齿轮与箭头是字形，没法像带文字的按钮那样挂 AccessKey，所以用窗口级组合键补上键盘入口：
    /// Alt+S 开设置、Alt+← 退回"没选中"。<c>Alt</c> 按住时实际键码在 <see cref="KeyEventArgs.SystemKey"/> 上。
    /// 行的右键菜单也在这里补：菜单挂在行模板里的 Grid 上，而 WPF 只认"焦点元素自己的 ContextMenu"，
    /// 那个 Grid 永远拿不到焦点，所以 Shift+F10 / 菜单键本来什么都不会发生。
    /// </summary>
    private void OnPreviewKeyDown(object sender, KeyEventArgs e)
    {
        // 日期浮层开着时 Esc 先收浮层，而不是退到别的地方
        if (e.Key == Key.Escape && DatePickerOpen)
        {
            SetDatePickerOpen(false);
            e.Handled = true;
            return;
        }

        // 日期按钮是字形+文字，键盘入口仍挂在窗口级：Ctrl+G 开/收日期浮层
        if (e.Key == Key.G && Keyboard.Modifiers == ModifierKeys.Control)
        {
            if (ToggleDatePicker()) e.Handled = true;
            return;
        }

        if (e.Key == Key.Apps || (e.Key == Key.F10 && Keyboard.Modifiers == ModifierKeys.Shift))
        {
            if (OpenRowMenuForKeyboard() is not null) e.Handled = true;
            return;
        }

        if (Keyboard.Modifiers != ModifierKeys.Alt) return;
        if (e.SystemKey == Key.S)
        {
            SettingsRequested?.Invoke();
            e.Handled = true;
        }
        else if (e.SystemKey == Key.Left && _model.Selected is not null)
        {
            _model.CloseConversation();
            e.Handled = true;
        }
    }

    private ContextMenu? _rowMenu;

    /// <summary>键盘刚开出来的行菜单（关掉就没有了）：测试拿不到模板里那颗菜单实例，只能从窗口问。</summary>
    public ContextMenu? RowMenuProbe => _rowMenu is { IsOpen: true } ? _rowMenu : null;

    /// <summary>
    /// 键盘开"这一行"的菜单。挑的是<b>列表里选中的那一条</b>而不是"最后一个拿焦点的元素"：
    /// 上下键在列表里走的时候，用户眼里的"这一行"就是选中行。
    /// 没选中、或者那一行还没生成出来（虚拟化下视口外的行没有容器）时什么都不做。
    /// </summary>
    public ContextMenu? OpenRowMenuForKeyboard()
    {
        if (ConversationList.ItemContainerGenerator.ContainerFromItem(ConversationList.SelectedItem)
            is not ListBoxItem container) return null;
        if (MenuIn(container) is not { } menu) return null;

        // 模板里那份菜单的落点本来是 MousePoint（右键在哪就在哪开）。键盘开的时候没有鼠标可依，
        // 贴着行下面落——这也是 WPF 自己给键盘开菜单时的落法。关掉要还回去，
        // 否则这一行以后再被右键，也会跑到行下面去。
        menu.Closed += RestoreMousePlacement;
        menu.PlacementTarget = container;
        menu.Placement = PlacementMode.Bottom;
        menu.IsOpen = true;
        return _rowMenu = menu;
    }

    /// <summary>键盘开过的那颗菜单关掉时把落点还给鼠标。</summary>
    private static readonly RoutedEventHandler RestoreMousePlacement = (sender, _) =>
    {
        if (sender is ContextMenu menu) menu.Placement = PlacementMode.MousePoint;
    };

    /// <summary>日期浮层当前翻到哪个月（每月 1 号）。打开时按"已筛的那天"或今天落位。</summary>
    private DateTime _pickerMonth = new(DateTime.Today.Year, DateTime.Today.Month, 1);

    /// <summary>日期浮层开着没有。测试从窗口问——浮层内容是按月现搭的，拿不到别的实例。</summary>
    public bool DatePopupProbe => DatePickerOpen;

    private bool DatePickerOpen => DateOverlay.Visibility == Visibility.Visible;

    private void SetDatePickerOpen(bool open) =>
        DateOverlay.Visibility = open ? Visibility.Visible : Visibility.Collapsed;

    /// <summary>点遮罩上卡片以外的任何地方收起。卡片自己的按钮会在冒泡前把点击吃掉，
    /// 这里再按"鼠标在不在卡片上"兜一层：标题区这类没有按钮的空白也不该关窗。</summary>
    private void OnDateOverlayBackdrop(object sender, MouseButtonEventArgs e)
    {
        if (!DatePickerCard.IsMouseOver) SetDatePickerOpen(false);
    }

    /// <summary>浮层里某一天那颗按钮（测试点它）；不在本月或没搭出来时返回 null。</summary>
    public RadioButton? DatePickerDayProbe(string day) => DateDayGrid.Children.OfType<RadioButton>()
        .FirstOrDefault(r => (string?)r.Tag == day);

    /// <summary>浮层底部"查看全部消息"露没露（只有筛着的时候才给这个出口）。</summary>
    public Visibility DateClearButtonProbe => DateClearButton.Visibility;

    /// <summary>日期浮层里现在摆着几颗可点的日子（调试与用例用）。</summary>
    public int DatePickerDayCountProbe => DateDayGrid.Children.OfType<RadioButton>().Count();

    private void OnDateFilterClicked(object sender, RoutedEventArgs e) => ToggleDatePicker();

    private void OnClearDateFilter(object sender, RoutedEventArgs e) => _model.ClearDateFilter();

    private void OnDatePrevMonth(object sender, RoutedEventArgs e)
    {
        _pickerMonth = _pickerMonth.AddMonths(-1);
        BuildDatePicker();
    }

    private void OnDateNextMonth(object sender, RoutedEventArgs e)
    {
        _pickerMonth = _pickerMonth.AddMonths(1);
        BuildDatePicker();
    }

    private void OnDateToday(object sender, RoutedEventArgs e) => PickDay(DateTime.Today);

    /// <summary>开/收日期浮层。没开会话时没有可筛的对象，Ctrl+G 与按钮都当没按。</summary>
    public bool ToggleDatePicker()
    {
        if (_model.Selected is null || _model.Selected.IsDevice) return false;
        if (DatePickerOpen)
        {
            SetDatePickerOpen(false);
            return true;
        }

        OpenDatePicker();
        return true;
    }

    /// <summary>
    /// 打开"按日期查看"的月历。落位顺序：已筛的那一天 → 今天。
    /// 每天只按本地时区的自然日筛，不搜正文；有消息的日子加粗并在悬停时给出条数。
    /// </summary>
    public void OpenDatePicker()
    {
        if (_model.Selected is null || _model.Selected.IsDevice) return;
        var basis = _model.DateFilterDay;
        _pickerMonth = DateTime.TryParseExact(basis, "yyyy-MM-dd", CultureInfo.InvariantCulture,
            DateTimeStyles.None, out var selected)
            ? new DateTime(selected.Year, selected.Month, 1)
            : new DateTime(DateTime.Today.Year, DateTime.Today.Month, 1);
        BuildDatePicker();
        SetDatePickerOpen(true);
        // 键盘开出来时焦点要落进浮层，否则 Tab/方向键还留在后面的窗口上
        var focus = DatePickerDayProbe(_model.DateFilterDay ?? string.Empty)
                    ?? DateDayGrid.Children.OfType<RadioButton>().FirstOrDefault();
        focus?.Dispatcher.BeginInvoke(new Action(() => focus.Focus()));
    }

    /// <summary>按 <see cref="_pickerMonth"/> 重搭这一页：周一为第一列，共 6 行；邻月的格子留空。</summary>
    private void BuildDatePicker()
    {
        DateMonthTitle.Text = _pickerMonth.ToString("yyyy年M月", CultureInfo.InvariantCulture);
        DateClearButton.Visibility = _model.IsDateFiltered ? Visibility.Visible : Visibility.Collapsed;

        var counts = _model.MessageDays().ToDictionary(d => d.Day, d => d.Count);
        DateDayGrid.Children.Clear();

        // 周一当第一列：DayOfWeek 的周日是 0，先挪到"周一=0"再取模
        var offset = ((int)_pickerMonth.DayOfWeek + 6) % 7;
        var start = _pickerMonth.AddDays(-offset);
        for (var i = 0; i < 42; i++)
        {
            var date = start.AddDays(i);
            if (date.Month != _pickerMonth.Month)
            {
                DateDayGrid.Children.Add(new Border());
                continue;
            }

            var key = date.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            counts.TryGetValue(key, out var count);
            var cell = new RadioButton
            {
                Style = (Style)FindResource("Calendar.Day"),
                Content = date.Day.ToString(CultureInfo.InvariantCulture),
                Tag = key,
                IsChecked = key == _model.DateFilterDay,
                ToolTip = count > 0
                    ? $"{date.Month}月{date.Day}日 · {count} 条"
                    : $"{date.Month}月{date.Day}日",
            };
            AutomationProperties.SetName(cell, count > 0
                ? $"{date.Month}月{date.Day}日，{count} 条"
                : $"{date.Month}月{date.Day}日");
            if (count > 0) cell.FontWeight = FontWeights.SemiBold;
            cell.Click += (_, _) => PickDay(date);
            DateDayGrid.Children.Add(cell);
        }
    }

    private void PickDay(DateTime day)
    {
        _model.SetDateFilter(day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        SetDatePickerOpen(false);
    }

    /// <summary>行尾「更多」的可见性：选中、hover 或键盘焦点落在这行时才露出来。</summary>
    public Visibility RowMoreProbe(int index) =>
        ConversationList.ItemContainerGenerator.ContainerFromIndex(index) is ListBoxItem item
        && NameIn(item, "RowMore") is Button more
            ? more.Visibility
            : Visibility.Collapsed;

    private static FrameworkElement? NameIn(DependencyObject root, string name)
    {
        if (root is FrameworkElement named && named.Name == name) return named;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            if (NameIn(VisualTreeHelper.GetChild(root, i), name) is { } found) return found;
        }

        return null;
    }

    /// <summary>行模板的根节点上挂的就是那颗菜单：容器 → 内容宿主 → 模板根，逐层往下找。</summary>
    private static ContextMenu? MenuIn(DependencyObject root)
    {
        if (root is FrameworkElement { ContextMenu: { } own }) return own;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            if (MenuIn(VisualTreeHelper.GetChild(root, i)) is { } found) return found;
        }

        return null;
    }

    /// <summary>菜单项收到的只有 <see cref="MenuItem"/>，那一行的数据要从弹出树反查回来。
    /// <c>DataContext</c> 与 <c>PlacementTarget.DataContext</c> 两条都试：ContextMenu 住在弹出树上，
    /// 它的数据上下文是从放置目标继承来的，两处都认一次就不必赌 WPF 的版本行为。</summary>
    private static ConversationItem? RowOf(object sender) => sender switch
    {
        MenuItem item when item.DataContext is ConversationItem own => own,
        MenuItem item => (item.Parent as ContextMenu)?.PlacementTarget is FrameworkElement target
            ? target.DataContext as ConversationItem
            : null,
        _ => null
    };

    /// <summary>复制这一条的文字。剪贴板被别的进程攥着时 <c>SetText</c> 会抛，而这行字本来就在屏幕上，
    /// 抄得走就不值得为它弹一个框（与设置页那份 <c>CopyToClipboard</c> 同一个口径）。</summary>
    private static void CopyText(string text)
    {
        if (string.IsNullOrEmpty(text)) return;
        try
        {
            Clipboard.SetText(text);
        }
        catch (System.Runtime.InteropServices.ExternalException)
        {
            // 远程桌面/密码管理器锁着剪贴板：这一次没复制上，屏幕上那份还在
        }
    }

    /// <summary>
    /// 右键"复制图片"：取 <c>size=full</c> 那一份，不是把缩略图放大充数（同看图窗的口径）。
    /// 取不到要说一句人话——剪贴板里悄悄躺着一张上一次复制的图，比什么都没发生更难查。
    /// </summary>
    private async Task CopyImageAsync(string msgId)
    {
        try
        {
            var asset = await _media.ImageAsync(Identity(), msgId, 0, false);
            if (ImageSourceOf.FromBytes(asset.Bytes) is { } image)
            {
                Clipboard.SetImage(image);
                return;
            }

            ShowNotice(asset.Placeholder is { Length: > 0 } text ? text : "这张图片暂时取不到",
                NoticeTone.Warning);
        }
        catch (Exception)
        {
            ShowNotice("这张图片暂时取不到", NoticeTone.Warning);
        }
    }

    // ---- 托盘（W13）-------------------------------------------------------------------------------

    /// <summary>窗口这边每次重画都通知装配层来取一次 tooltip 的内容：未读数和连接状态都是这边的账，
    /// 托盘不该自己再算一遍。</summary>
    public event Action? TrayRefresh;

    /// <summary>点了顶栏的"设置"。开哪扇窗、给它哪些服务，都是装配那一层（App）的事。</summary>
    public event Action? SettingsRequested;

    /// <summary>空态里的"新建或加入频道"：同样由装配层开窗，但明确落在频道页。</summary>
    public event Action? ChannelsRequested;

    /// <summary>空态上那颗"重试"：再跑一次开机回放。引擎在装配层手里，这里只把话交出去。</summary>
    public event Action? RestoreRequested;

    /// <summary>回放开始（开机或重试）。三态判定在模型里，这一页只是把装配层的两次调用递进去。</summary>
    public void BeginRestore() => _model.BeginRestore();

    /// <summary>回放收工。结局由引擎给：成 / 被取消 / 没取回来，后两种不能混成一句"还没有消息"。</summary>
    public void EndRestore(ReplayOutcome outcome) => _model.EndRestore(outcome);

    /// <summary>托盘那一行的两样输入：状态文案与未读总数。
    /// 这里给的是带原因的那半句（<see cref="MainModel.StateDetail"/>）而不是顶栏那两字——
    /// 托盘气泡有的是宽度，而它常常是用户唯一还看着的地方（主窗已经收到托盘里去了）。</summary>
    public string TrayState => _engine is null ? string.Empty : MainModel.StateDetail(_engine.State);

    /// <summary>未读总数取的是 <see cref="Refresh"/> 那一趟查询算出来的数：调用点在 TrayRefresh 里，
    /// 也就是说这一句永远发生在同一轮的列表查询之后，取现成的比再扫一遍会话表既准又省。</summary>
    public int TrayUnread => _trayUnread >= 0 ? _trayUnread : _model.TotalUnread();

    /// <summary>关窗退到托盘：只是藏起来，引擎、库、订阅都留在原处（§8.1）。</summary>
    public void HideToTray()
    {
        Hide();
        // 藏起来的窗口不算"看着"：再来的消息要照常弹（Activated/Deactivated 未必在每一版系统上都补这一拍）
        UpdateWatched();
    }

    /// <summary>从托盘或点通知回到前台：最小化过的要一并恢复正常态，否则 Activate bring 不出内容。</summary>
    public void ShowFromTray()
    {
        if (!IsVisible) Show();
        if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
        Activate();
    }

    /// <summary>别的来源改了库（通知上的"全部已读"、另一台设备的 read 帧到了窗口却藏着）：重画一次。
    /// 会话列表每次都是现从库里取的，所以这里不需要模型配合做任何失效。</summary>
    public void Repaint() => Refresh();

    /// <summary>长连接推来的设备消息：当前右侧正开着这条设备会话时直接进气泡列表。</summary>
    public void HandleDeviceMessage(DeviceMessageFrame frame)
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(() => HandleDeviceMessage(frame));
            return;
        }

        if (_model.Selected is { IsDevice: true } sel && _devicePanel?.PeerId == sel.SenderId)
            _devicePanel.HandleMessage(frame);
    }

    /// <summary>用例入口：把引擎那条"状态变了 → 重取当前会话 + 异步抬会话表 → 画一屏"的路走一遍。
    /// 真引擎的状态只跟网络事件走，用例等不到一个确定时刻；而这条路的要点正是"画是异步回来的"。</summary>
    public void ApplyStateForTest(SyncState state) => ApplyEngineState(state);

    /// <summary>
    /// §8.4 W13 的验收点：通知点进来要落在<b>那一条</b>会话上。
    /// </summary>
    public void OpenConversation(string channelNo, string senderId)
    {
        // 这里不再自己 Refresh 一次：Open 结尾的 Raise 在同一次派发周期里就把整屏画过了
        // （HandleTarget 一定在 dispatcher 上，见 App.xaml.cs:99），再画一遍等于把这一拍的时间翻倍
        OpenAndSnap(channelNo, senderId);
    }

    /// <summary>画刷是 <c>Application.Resources</c> 那两份 token 字典的快照，所以换主题时要作废重建。</summary>
    private MarkdownStyle PaintStyle() => _style ??= MarkdownStyle.FromResources() with { Copy = CopyText };

    // ---- 前台看着哪条会话 -------------------------------------------------------------------------

    /// <summary>前台正看着哪条会话（"频道|发送者"；不在前台就是 null）。只在 UI 线程写；
    /// 引擎在同步线程上读，所以用 volatile 引用一次交换——读到的总是完整的某一版。</summary>
    private volatile string? _watched;

    /// <summary>装配层把它交给引擎（<see cref="SyncEngine"/> 的 isWatched）：这条会话来消息就不弹。
    /// 任何线程都会调，所以这里只比一份快照，不现场碰窗口对象。</summary>
    public bool IsWatching(string channelNo, string senderId) =>
        _watched is { } key && key == WatchedKey(channelNo, senderId);

    /// <summary>"前台看着"的判定本体（纯函数，便于用例断）：藏到托盘、最小化、失去焦点都算没看着。</summary>
    public static string? WatchedKeyOf(bool active, bool visible, WindowState state, ConversationItem? selected) =>
        active && visible && state != WindowState.Minimized && selected is { } sel
            ? WatchedKey(sel.ChannelNo, sel.SenderId)
            : null;

    private static string WatchedKey(string channelNo, string senderId) => channelNo + "|" + senderId;

    /// <summary>焦点、可见性、选中项变了都从这一句重取快照；引擎读的只有它。</summary>
    private void UpdateWatched() =>
        _watched = WatchedKeyOf(IsActive, IsVisible, WindowState, _model.Selected);

    protected override void OnContentRendered(EventArgs e)
    {
        base.OnContentRendered(e);
        // 后台启动（自启）那条路在 Show 之前就跑过一次 Refresh，但它被 IsLoaded 挡在绘制之前：
        // Show 之后这一下才是第一屏
        Refresh();

        // 第一屏的焦点给会话列表：不指定的话它落在可视树第一颗按钮上（设置齿轮），
        // 键盘用户一进来按上下键什么都不会动。只放一次——之后从托盘回来不抢用户当下的焦点
        if (_focusPlaced) return;
        _focusPlaced = true;
        ConversationList.Focus();
    }

    private bool _focusPlaced;

    private bool _wired;

    /// <summary>
    /// 把窗口上的订阅接起来。构造函数会调，所以后台启动（自启）那种"对象在、但一次都不 Show"
    /// 的形态也照样能收消息、刷托盘。方法自身幂等。
    /// </summary>
    private void Wire()
    {
        if (_wired) return;
        _wired = true;
        ConversationList.SelectionChanged += OnConversationSelected;
        BackButton.Click += (_, _) =>
        {
            _model.CloseConversation();
            UpdateWatched();
        };
        // 滚动条在 ItemsControl 的模板里（虚拟化要求它自己就是滚动内容的宿主），所以用冒泡的事件接：
        // 直接订阅哪个实例都行，ScrollChanged 会从模板里那个 ScrollViewer 冒上来
        Timeline.AddHandler(ScrollViewer.ScrollChangedEvent,
            new ScrollChangedEventHandler(OnTimelineScrollChanged));
        // 滚轮在隧道阶段就接住：气泡正文是 FlowDocumentScrollViewer，它内部那层 ScrollViewer
        // 即使滚动条关着也会把滚轮吃掉（指针停在字上就滚不动，挪到空白处才滚得动）。
        // 在这一层统一处理，落在时间线上的滚轮才跟手
        Timeline.PreviewMouseWheel += OnTimelinePreviewMouseWheel;
        SizeChanged += (_, _) => ApplyPaneWidth();
        PreviewKeyDown += OnPreviewKeyDown;

        // 模型的"变了"可能来自线程池（搜索的服务端那半段就是 ConfigureAwait(false) 回来的），
        // 所以订阅的这一层负责把重画送回 UI 线程
        _model.Changed += OnModelChanged;
        ThemeManager.Changed += OnThemeChanged;
        // "前台看着哪条会话"的快照：焦点、可见性、最小化都从这几条事件上重取
        Activated += (_, _) => UpdateWatched();
        Deactivated += (_, _) => UpdateWatched();
        StateChanged += (_, _) => UpdateWatched();
        if (_engine is not null)
        {
            _engine.StateChanged += OnEngineState;
            // 游标原地的新帧：状态不会变，重画只能靠这一枪
            _engine.MessageApplied += OnEngineMessageApplied;
            ApplyEngineState(_engine.State);
        }
    }

    protected override void OnClosed(EventArgs e)
    {
        _watched = null;
        _devicePanel?.Detach();
        _model.Changed -= OnModelChanged;
        ThemeManager.Changed -= OnThemeChanged;
        _media.AvatarInvalidated -= AvatarBox.Invalidate;
        if (_engine is not null) _engine.StateChanged -= OnEngineState;
        if (_engine is not null) _engine.MessageApplied -= OnEngineMessageApplied;
        // 停引擎与释放库归装配它们的那一层（App）：窗口只管自己这一屏的订阅
        base.OnClosed(e);
    }

    // ---- 重画 -------------------------------------------------------------------------------------

    /// <summary>后台线程已排过一次重画（Interlocked 置位）。一批帧连发 Raise 时，
    /// 同一派发周期只画一次：落库高峰不把 Dispatcher 队列灌满。</summary>
    private int _refreshQueued;

    /// <summary>最近一次"从库里抬会话表"的代数。查询已经在别的线程上跑时又来了更新的一屏
    /// （用户点了会话、或者引擎又落了帧），回来的那一趟就是旧账，不能再盖到屏上。
    /// 只在 UI 线程上读写。</summary>
    private int _refreshEpoch;

    private void OnModelChanged()
    {
        if (!Dispatcher.CheckAccess())
        {
            if (Interlocked.Exchange(ref _refreshQueued, 1) == 0)
                Dispatcher.BeginInvoke(Refresh);
            return;
        }

        Refresh();
    }

    /// <summary>换主题不动模型，只作废画刷快照再重画一棵树：会话行圆点和气泡左竖条都是绑定时算一次的。</summary>
    private void OnThemeChanged()
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(OnThemeChanged);
            return;
        }

        _style = null;
        Refresh();
    }

    private void Refresh()
    {
        // 排过队的那次走到这里就算数；画到一半又有新帧落库，会再置位并排下一次
        Interlocked.Exchange(ref _refreshQueued, 0);
        // 这一趟是同步问库的，比在飞的那次异步查询更新：让它的续延回来时自己作废
        ++_refreshEpoch;
        // 会话表这一趟查询喂两处（左栏与托盘角标）：以前各问一次，等于每轮重画多扫一遍会话表
        var listed = Stopwatch.StartNew();
        var conversations = _model.Conversations();
        _switchListMs += listed.ElapsedMilliseconds;
        RefreshWith(conversations);
    }

    /// <summary>
    /// 引擎落帧之后的那条重画：会话表那一趟查询挪到线程池。<c>Conversations()</c> 对同一张表
    /// 做一趟扫描并用锁护着（<see cref="Views.MainModel.Conversations"/> 底下是 DeviceStore 的
    /// <c>_gate</c>），而它以前是每来一帧就在 UI 线程上扫一遍——帧密的时候那一拍正是输入和渲染
    /// 排队的位置。抬回来的列表要再过一次代数：这一趟读的是旧账还是新账，只有 UI 线程上那枚
    /// <see cref="_refreshEpoch"/> 说了算。文案几处都写"帧"是因为它由引擎状态变更驱动。
    ///
    /// 用户直接操作的那几条路（点会话、换主题、重画）仍然是同步的 <see cref="Refresh"/>：
    /// 那些路径没有"一拍之后还会再来一帧"的兜底，异步化只会让点下去的反馈凭空晚一帧。
    /// </summary>
    private async Task RefreshAfterFrameAsync()
    {
        Interlocked.Exchange(ref _refreshQueued, 0);
        var epoch = ++_refreshEpoch;
        var listed = Stopwatch.StartNew();
        IReadOnlyList<ConversationItem> conversations;
        try
        {
            conversations = await Task.Run(() => _model.Conversations()).ConfigureAwait(false);
        }
        catch (Exception)
        {
            // 问库失败就留着屏上这一份：下一帧落库还会再来一次，不值得拿一次刷新去赌
            return;
        }

        // 明确回 UI 线程：这个类的续延别处都靠 SynchronizationContext，但这一条是"画屏"，
        // 没有可退让的余地（用例那种自己搭 Dispatcher 的线程上，同步上下文未必还在）
        await Dispatcher.InvokeAsync(() =>
        {
            if (epoch != _refreshEpoch) return;
            _switchListMs += listed.ElapsedMilliseconds;
            RefreshWith(conversations);
            // 落底必须排在"这一屏已经画进树里"之后：查询在飞的那段时间里先滚，滚的是旧 extent，
            // 新补的那几行就停在屏幕下面，还会被 ScrollChanged 判成"用户自己翻上去了"
            _ = ScrollToBottomAsync();
        });
    }

    private void RefreshWith(IReadOnlyList<ConversationItem> conversations)
    {
        _trayUnread = conversations.Sum(c => c.UnreadCount);
        // 托盘那一行先报：它读的是纯模型的账（未读数、连接状态），和这一屏画没画出来没有关系。
        // 放在 IsLoaded 之后会漏掉两种常态——"启动就最小化到托盘"根本没渲染过内容，
        // 而关闭后再打开会话（HideToTray 的那条路）窗口也没机会自己重画
        TrayRefresh?.Invoke();
        if (!IsLoaded) return;
        var style = PaintStyle();

        RenderConversations(conversations);
        RenderTimeline(style);
        PaintNewBelow();
        PaintOlderNotice();
        ApplyPaneWidth();
        // 排到这一轮的最后：列宽刚钉好，预热那一趟量的才是真那趟要用的宽度。它只在系统空闲时敲门，
        // 排在前面的任何输入/渲染都不等它
        QueuePrewarm(conversations);
    }

    /// <summary>§9.3 的"新消息"胶囊：数的是"用户没贴在底部时落进来的那几条"，一回到栈底就清零。
    /// 日期筛选是一屏查出来的历史，没有"底部之外又来了新消息"这回事，胶囊在这一屏不出现。</summary>
    private void PaintNewBelow()
    {
        var count = _model.IsDateFiltered || _model.Selected is { IsDevice: true } ? 0 : _newBelow;
        NewBelow.Visibility = count > 0 ? Visibility.Visible : Visibility.Collapsed;
        NewBelowText.Text = count > 0 ? MainModel.NewBelowLabel(count) : string.Empty;
    }

    /// <summary>顶栏那两样：日期按钮（打开会话才有）、"只看某一天"的胶囊（筛着才有）。</summary>
    private void PaintDateFilter(bool opened)
    {
        DateFilterButton.Visibility = opened ? Visibility.Visible : Visibility.Collapsed;
        var filtered = opened && _model.IsDateFiltered;
        DateFilterChip.Visibility = filtered ? Visibility.Visible : Visibility.Collapsed;
        DateFilterChipText.Text = filtered ? "只看 " + _model.DateFilterLabel : string.Empty;
        // 会话都关掉了，浮层不该继续挂在一个已经没有筛选对象的顶栏下面
        if (!opened) SetDatePickerOpen(false);
    }

    /// <summary>
    /// 服务端补历史那一格的两张脸：正在取（按不了）/ 没取回来（点一下重试）。
    /// 只有这条会话真翻到 7 天窗口上沿之后才可能出现。
    /// </summary>
    private void PaintOlderNotice()
    {
        if (_model.Selected is { IsDevice: true })
        {
            OlderNotice.Visibility = Visibility.Collapsed;
            OlderNoticeText.Text = string.Empty;
            return;
        }

        // 筛着日期时这一屏是查出来的某一天，服务端补历史那条线不在这一屏的账上
        var filtered = _model.IsDateFiltered;
        var loading = !filtered && _model.IsLoadingOlder;
        var failed = !filtered && !loading && _model.OlderHistoryFailed && _model.CanFetchOlder;
        OlderNotice.Visibility = loading || failed ? Visibility.Visible : Visibility.Collapsed;
        OlderNotice.IsEnabled = failed;
        OlderNoticeText.Text = loading
            ? "正在取更早的历史…"
            : failed ? "更早的历史没取回来，点此重试" : string.Empty;
    }

    private void RenderConversations(IReadOnlyList<ConversationItem> conversations)
    {
        var selected = _model.Selected;
        _applyingSelection = true;
        // 选中项要在"这一栏现在真正拿着的那一份行"里找，拿新取的 conversations 去比会选空
        var live = SyncConversations(conversations);
        ConversationList.SelectedItem = selected is null
            ? null
            : Find(live, selected.ChannelNo, selected.SenderId);
        _applyingSelection = false;
        // 空列表在 PC 上不会像手机那样一眼看出"是没消息还是没加载出来"，所以这句话得自己说；
        // 说哪一句由模型的三态定（正在取 / 确实没有 / 没取回来），窗口不自己拼
        var empty = conversations.Count == 0;
        ConversationEmpty.Visibility = empty ? Visibility.Visible : Visibility.Collapsed;
        if (empty) PaintConversationEmpty(_model.ConversationEmptyState);
    }

    /// <summary>
    /// 把会话列表对齐到 <paramref name="conversations"/>：整栏换 <c>ItemsSource</c> 是"一次 Reset + 每一行
    /// 重新生成容器"，而切会话这一拍里左栏的内容其实一条都没变——实测一行 1.1ms，八行 9ms，
    /// 三四十行就是三十几毫秒，而且每点一次都付一遍。
    /// 这里换三件事：值没变的行沿用<b>同一个实例</b>（一个通知都不发，容器不动）、值变了的行按下标
    /// Replace（容器留着只重绑）、只有真的多出来或少掉的那几行才 Add / Remove。
    /// </summary>
    private ObservableCollection<ConversationItem> SyncConversations(IReadOnlyList<ConversationItem> conversations)
    {
        if (_convRows is not { } rows)
        {
            rows = _convRows = new ObservableCollection<ConversationItem>();
            ConversationList.ItemsSource = rows;
        }

        // 上一份还在的实例先按主键索引：ConversationItem 是 record，值相等就是"这一行没变"
        var previous = new Dictionary<(string, string), ConversationItem>(rows.Count);
        foreach (var r in rows) previous[(r.ChannelNo, r.SenderId)] = r;

        // 没变的沿用老实例、变了或新出现的用新的——后面比的是引用，换了实例就会被认出来
        var next = new ConversationItem[conversations.Count];
        for (var i = 0; i < conversations.Count; i++)
        {
            var c = conversations[i];
            next[i] = previous.TryGetValue((c.ChannelNo, c.SenderId), out var old) && old.Equals(c) ? old : c;
        }

        var wanted = new HashSet<(string, string)>(next.Length);
        foreach (var n in next) wanted.Add((n.ChannelNo, n.SenderId));
        // 会话被清空或删掉了：从后往前摘，下标不会错位
        for (var i = rows.Count - 1; i >= 0; i--)
            if (!wanted.Contains((rows[i].ChannelNo, rows[i].SenderId))) rows.RemoveAt(i);

        // 剩下的按目标位置摆平：置顶、新消息上来的那些会挪位，挪位在这一栏只有几行，
        // 逐格 Replace 比"整栏重排"少一次 Reset
        for (var i = 0; i < next.Length; i++)
        {
            if (i < rows.Count)
            {
                if (!ReferenceEquals(rows[i], next[i])) rows[i] = next[i];
            }
            else rows.Add(next[i]);
        }
        while (rows.Count > next.Length) rows.RemoveAt(rows.Count - 1);
        return rows;
    }

    /// <summary>列表空态的三样：标题、说明、底下那颗按钮（有去向时才出现）。</summary>
    private void PaintConversationEmpty(MainModel.EmptyState empty)
    {
        ConversationEmptyTitle.Text = empty.Title;
        ConversationEmptyDetail.Text = empty.Detail;
        ConversationEmptyDetail.Visibility = string.IsNullOrEmpty(empty.Detail)
            ? Visibility.Collapsed
            : Visibility.Visible;
        ConversationEmptyButton.Visibility =
            empty.Action == MainModel.EmptyAction.None ? Visibility.Collapsed : Visibility.Visible;
        ConversationEmptyButton.Content =
            empty.Action == MainModel.EmptyAction.Retry ? "重试" : "新建或加入频道";
        ConversationEmptyButton.Tag = empty.Action;
    }

    /// <summary>
    /// 把时间线那一份行数据同步成 <paramref name="next"/>：同一条会话里头尾相同的都留着，只换中间那段。
    /// 来新消息于是只是尾部追加，往上补一页只是头部插入，两种都不动整条集合——
    /// 整份换掉的代价不只是重建所有行，连"正在读的是哪一条"也会一起丢掉。
    /// 换了会话就另说：那一份集合整个换掉（见下面的注释）。
    /// </summary>
    private void SyncTimeline(IReadOnlyList<TimelineItem> next)
    {
        var selected = _model.Selected;
        var key = selected is null ? ((string, string)?)null : (selected.ChannelNo, selected.SenderId);

        // 换会话时整份换掉：逐条 RemoveAt / Insert 会让面板为每一对通知回收一次容器、
        // 重建一次行——切一次会话就是上百次。整份换掉只有一次 Reset，面板丢一次容器再按视口生成一次。
        //
        // 整段必须留在这一拍里做完：中途只要把控制权交回消息循环，中间的帧就会被画出来
        // （先看到新会话的顶部，再跳到底部）。同步做，用户看到的只有"上一屏 → 新一屏的底部"。
        //
        // 换之前把偏移停在上一屏的底，不是归零：新会话本来就要落到底，从 0 开始量出来的
        // 是顶部那一屏，落底还得再量一遍——两屏白建。50 条的一批实测，起点归零是 274/350 ms，
        // 接着上一屏的底是 210/240 ms。上一屏本身不满一屏时这个偏移是 0，落点仍然是底部。
        if (_rows is not { } rows || key != _syncedTo)
        {
            _syncedTo = key;
            _timelineSettled = false;
            var swapped = _rows = new ObservableCollection<TimelineItem>(next);
            var scroller = TimelineScroll;
            var start = scroller?.ScrollableHeight ?? 0;
            Timeline.ItemsSource = swapped;
            // 偏移在换集合之前取、换完立刻写回去：晚一步面板就会拿旧偏移去新列表里
            // 找"哪一条落在那个高度"，没有行高表只能从第一条开始一条条建出来量，51 行全建一遍。
            scroller?.ScrollToVerticalOffset(start);
            // 落底要走几个来回：面板的 extent 是按已量过的行估出来的，每落一次就把最后几行真建出来、
            // 把估算修正一次。实测（debug，12 条）三趟 122.6 / 13.9 / 1.3 ms：前两趟在量行，
            // 第三趟只是确认。试过"偏移稳定就收"：ScrollToEnd 的偏移要到下一趟布局才生效，
            // 第二趟读到的仍是 0 会骗人早收、留下没落到底的一截；省不到 1.5 ms，保持三趟。
            var measure = Stopwatch.StartNew();
            for (var attempt = 0; attempt < 3; attempt++)
            {
                Timeline.UpdateLayout();
                scroller?.ScrollToEnd();
            }

            _switchMeasureMs += measure.ElapsedMilliseconds;

            _stuckToBottom = true;
            _newBelow = 0;
            PaintNewBelow();
            _timelineSettled = true;
            return;
        }

        // 行都是 record：值相等就是"这一行没变"，不必拿引用去猜
        var head = 0;
        while (head < rows.Count && head < next.Count && Equals(rows[head], next[head])) head++;
        var tail = 0;
        while (tail < rows.Count - head && tail < next.Count - head
               && Equals(rows[rows.Count - 1 - tail], next[next.Count - 1 - tail])) tail++;

        var gone = rows.Count - head - tail;
        var added = next.Count - head - tail;
        for (var i = 0; i < gone; i++) rows.RemoveAt(head);
        for (var i = 0; i < added; i++) rows.Insert(head + i, next[head + i]);
    }

    private void RenderTimeline(MarkdownStyle style)
    {
        if (_model.Selected is { IsDevice: true } device)
        {
            NoConversationBar.Visibility = Visibility.Collapsed;
            ConversationTitle.Text = device.DisplayName;
            PaintDateFilter(false);
            TimelineEmpty.Visibility = Visibility.Collapsed;
            OlderNotice.Visibility = Visibility.Collapsed;
            ChannelTimelinePane.Visibility = Visibility.Collapsed;
            if (_client is not null && _peer is not null)
            {
                EnsureDeviceChat(device, style);
                DeviceChatHost.Visibility = Visibility.Visible;
            }
            else
            {
                DeviceChatHost.Visibility = Visibility.Collapsed;
            }

            return;
        }

        DeviceChatHost.Visibility = Visibility.Collapsed;
        if (_devicePanel is { PeerId: not null }) _devicePanel.Detach();
        ChannelTimelinePane.Visibility = Visibility.Visible;

        // 这一段是"切会话卡不卡"里唯一还没被拆开看的部分，所以再分两半：建行与换集合记在
        // _switchBuildMs，量底那三趟记在 _switchMeasureMs（后者由 SyncTimeline 自己入账）
        var laid = Stopwatch.StartNew();
        var measuredBefore = _switchMeasureMs;
        var items = _model.Timeline();
        // 配置先摆好再换数据：换上去的那一趟就按它建行，晚一步的话新行拿到的还是旧主题那份画刷
        RowConfig = ConfigFor(style);
        SyncTimeline(items);
        _switchBuildMs += laid.ElapsedMilliseconds - (_switchMeasureMs - measuredBefore);

        var opened = _model.Selected is not null;
        NoConversationBar.Visibility = opened ? Visibility.Collapsed : Visibility.Visible;
        ConversationTitle.Text = _model.Selected?.DisplayName ?? string.Empty;
        PaintDateFilter(opened);
        // 筛的日子变了就是换了一屏（选一天或清掉筛选）：落到这一屏的底部，别把上一屏的偏移带过来
        if (_model.DateFilterDay != _paintedFilterDay)
        {
            _paintedFilterDay = _model.DateFilterDay;
            SnapToBottom();
        }
        // 打开的会话一条都没有：正在取 / 确实没有 / 没取回来，三句话都由模型定
        var empty = opened && items.Count == 0;
        TimelineEmpty.Visibility = empty ? Visibility.Visible : Visibility.Collapsed;
        if (empty) PaintTimelineEmpty(_model.TimelineEmptyState);
    }

    /// <summary>
    /// 行模板要的那份配置（见 <see cref="TimelineConfig"/>）。它只跟主题走：会话、滚动、未读都不在里面，
    /// 所以一轮里同一份能一直用下去。做成窗口的属性而不是每次直接塞给模板，是因为行是靠绑定取的——
    /// 换主题那一刻得能通知到已经建好的那几行。
    /// </summary>
    public static readonly DependencyProperty RowConfigProperty = DependencyProperty.Register(
        nameof(RowConfig), typeof(TimelineConfig), typeof(MainWindow), new PropertyMetadata(null));

    public TimelineConfig? RowConfig
    {
        get => (TimelineConfig?)GetValue(RowConfigProperty);
        set => SetValue(RowConfigProperty, value);
    }

    private TimelineConfig ConfigFor(MarkdownStyle style) =>
        _rowConfig is { } cached && ReferenceEquals(cached.Style, style)
            ? cached
            : _rowConfig = new TimelineConfig(style, item => MediaOf(item, style), OpenLink,
                id => _ = _model.ExpandAsync(id),
                new MessageCommands(
                    CopyText: CopyText,
                    CopyImage: id => _ = CopyImageAsync(id),
                    CopyLink: CopyText,
                    Delete: id => _ = DeleteMessageFromUiAsync(id)));

    // ---- 空闲预热 ---------------------------------------------------------------------------------

    /// <summary>
    /// 把左栏最靠前的几条会话排进预热的队。每一轮重画都重排一次（顺序会变、也会有新会话进来），
    /// 排在最前面的就是用户最可能下一个点的；正在看的那条不排，缓存里已经有它了。
    /// 上限是 <see cref="BubbleCache.RememberedConversations"/> 减一：加上正在看的这条正好装满，
    /// 再多铺就会把<b>当下这一条</b>的那一桶挤掉，预热反而变成让人更卡的原因。
    /// </summary>
    private void QueuePrewarm(IReadOnlyList<ConversationItem> conversations)
    {
        if (RowConfig is not { } config) return;
        if (!ReferenceEquals(_prewarmConfig, config))
        {
            _prewarmConfig = config;
            _prewarmed.Clear();
        }

        var next = new List<(string ChannelNo, string SenderId)>();
        foreach (var item in conversations)
        {
            if (item.IsDevice) continue;
            if (next.Count >= BubbleCache.RememberedConversations - 1) break;
            var key = (item.ChannelNo, item.SenderId);
            if (_prewarmed.Contains(key)) continue;
            if (_model.Selected is { } sel && sel.ChannelNo == key.Item1 && sel.SenderId == key.Item2) continue;
            next.Add(key);
        }

        if (next.SequenceEqual(_prewarmQueue))
        {
            SchedulePrewarm();
            return;
        }

        _prewarmQueue.Clear();
        _prewarmQueue.AddRange(next);
        ResetPrewarmPlan();
        SchedulePrewarm();
    }

    private void ResetPrewarmPlan()
    {
        _prewarmItems = null;
        _prewarmFrom = 0;
        _prewarmHeight = 0;
    }

    private void SchedulePrewarm()
    {
        if (_prewarmOp is not null || _prewarmQueue.Count == 0 || !IsLoaded) return;
        _prewarmOp = Dispatcher.BeginInvoke(DispatcherPriority.SystemIdle, new Action(PrewarmTick));
    }

    /// <summary>
    /// 一拍铺几条就收工，下一拍再来。列宽还没钉过（窗口从没摆布过）时这一拍什么都不做、也不再排——
    /// 钉列宽是 <see cref="ApplyPaneWidth"/> 的事，它跑过之后紧跟的就是下一次重画，那一轮会把这一趟重新排上。
    /// </summary>
    private void PrewarmTick()
    {
        _prewarmOp = null;
        if (!IsLoaded || _prewarmQueue.Count == 0) return;
        if (RowConfig is not { } config) return;
        var width = TimelinePresenter?.Width ?? 0;
        if (!double.IsFinite(width) || width <= 0) return;

        var head = _prewarmQueue[0];
        if (_model.Selected is { } sel && sel.ChannelNo == head.ChannelNo && sel.SenderId == head.SenderId)
        {
            // 用户已经点进来了：这一条的树正挂在屏上，再铺一遍没有意义，换下一条
            _prewarmQueue.RemoveAt(0);
            ResetPrewarmPlan();
            SchedulePrewarm();
            return;
        }

        // 这一条的第一屏还没开始铺：从最新的那几条起（点进来落的是底），累计高度从 0 量起
        if (_prewarmItems is null)
        {
            _prewarmItems = _model.PeekTimeline(head.ChannelNo, head.SenderId);
            _prewarmFrom = _prewarmItems.Count - 1;
            _prewarmHeight = 0;
        }

        var items = _prewarmItems;
        var viewport = TimelineScroll?.ViewportHeight ?? 0;
        var batch = 0;
        var enough = false;
        // 从尾部（最新的那几条）往前铺：点进来落的是底，屏外那半屏铺了也看不见
        for (; _prewarmFrom >= 0; _prewarmFrom--)
        {
            // 铺满一屏就算这一条完了：再往前铺的那几棵落在屏外，点进来时面板本来就不会量到它们，
            // 而缓存的额度要留给下一条会话
            if (viewport > 0 && _prewarmHeight >= viewport)
            {
                enough = true;
                break;
            }

            if (batch >= PrewarmBatch) break;
            var item = items[_prewarmFrom];
            if (item is MessageItem message && config.Cache.Contains(message)) continue;
            Prepare(config, width, item);
            batch++;
        }

        // 只剩"这一拍的时间用完了"这一种收工方式才要续排。另一种（铺满一屏 / 铺到列表头）必须把这一条
        // 从队里摘掉：留着它，下一拍进来还是同一句"高度够了"就地收工，整条队从此再也走不动。
        if (!enough && _prewarmFrom >= 0)
        {
            SchedulePrewarm();
            return;
        }

        _prewarmed.Add(head);
        _prewarmQueue.RemoveAt(0);
        ResetPrewarmPlan();
        SchedulePrewarm();
    }

    /// <summary>
    /// 建一棵、量一遍，然后把气泡摘下来放进缓存。<b>量的那一趟是这件事的全部意义</b>：
    /// 面板接上它时给的约束宽度与这里同一个（都是 <see cref="TimelinePresenter"/> 钉死的那一档），
    /// WPF 于是不再量第二遍，点进去那一拍只剩"生成容器"。
    ///
    /// 行是临时的，只用来把"整行宽"折成"气泡宽"（减掉气泡自己的外边距）——这条折算将来面板也会做一次。
    /// 存进缓存前必须先把它从这一行上摘干净：一个元素不许挂两个父节点（与切走时那一路同一条规矩）。
    /// </summary>
    private void Prepare(TimelineConfig config, double width, TimelineItem item)
    {
        var row = new TimelineRow { Config = config, Item = item };
        // 游离在可视树外的行继承不到窗口上的那几样度量开关（FontFamily、TextFormattingMode、UseLayoutRounding），
        // 而它们直接改字宽：不原样转过来，预热就是按另一套度量量的，接到树上那一刻还得重量一遍，白做。
        // SelectableBody 里把这三样转给标尺的那一段是同一个道理，只不过那儿转的是标尺。
        foreach (var dp in MetricProperties)
            row.SetValue(dp, Timeline.GetValue(dp));

        row.Measure(new Size(width, double.PositiveInfinity));
        _prewarmHeight += row.DesiredSize.Height;
        if (row.Child is not FrameworkElement bubble) return;
        row.Child = null;
        if (item is MessageItem message) config.Cache.Put(message, bubble);
    }

    /// <summary>影响字宽的那几样继承属性。预热那一趟和真那趟必须量在同一套度量上，否则真那趟还要重量一遍。</summary>
    private static readonly DependencyProperty[] MetricProperties =
    {
        TextElement.FontFamilyProperty, TextElement.FontSizeProperty, TextElement.FontWeightProperty,
        TextElement.FontStyleProperty, TextElement.FontStretchProperty,
        TextOptions.TextFormattingModeProperty, TextOptions.TextRenderingModeProperty,
        FrameworkElement.UseLayoutRoundingProperty, FrameworkElement.SnapsToDevicePixelsProperty,
        FlowDirectionProperty
    };

    private void PaintTimelineEmpty(MainModel.EmptyState empty)    {
        TimelineEmptyTitle.Text = empty.Title;
        TimelineRetryButton.Visibility =
            empty.Action == MainModel.EmptyAction.Retry ? Visibility.Visible : Visibility.Collapsed;
    }

    // ---- 交回模型 ---------------------------------------------------------------------------------

    private void OnConversationSelected(object sender, SelectionChangedEventArgs e)
    {
        if (_applyingSelection || ConversationList.SelectedItem is not ConversationItem item) return;
        OpenAndSnap(item.ChannelNo, item.SenderId);
    }

    private void EnsureDeviceChat(ConversationItem item, MarkdownStyle style)
    {
        if (_client is null || _peer is null) return;
        if (_devicePanel is null)
        {
            _devicePanel = new DeviceChatPanel();
            _devicePanel.ConversationChanged += () =>
            {
                if (Dispatcher.CheckAccess()) Refresh();
                else Dispatcher.BeginInvoke(Refresh);
            };
            DeviceChatHost.Content = _devicePanel;
        }

        var saved = _db.FindDeviceConversation(item.SenderId);
        var row = new DeviceRow(item.SenderId, item.DisplayName, saved?.Platform ?? "",
            0, 0, false, false);
        _devicePanel.Attach(_client, _identities, _peer, row, _db, style);
    }

    /// <summary>
    /// 打开一条会话、从底部看起，顺带把这一拍的分段耗时记进留痕（§ perf 第 1 步：微信那四条机制
    /// 动的是四段不同的账——取数、列表、建行、量底，先量出卡在哪一段才知道下一步该动哪一层）。
    /// 记时收在<b>这一拍返回之前</b>：留痕是进程全局的那一本，把一行写到下一个派发周期去，
    /// 就可能写进下一条用例刚开好的那个目录里（LogWiringTest 断的正是"目录里只该有我这行的那一句"）。
    /// </summary>
    private void OpenAndSnap(string channelNo, string senderId)
    {
        var clock = Stopwatch.StartNew();
        _switchListMs = _switchBuildMs = _switchMeasureMs = 0;
        _model.Open(channelNo, senderId);
        UpdateWatched();
        if (_model.Selected is { IsDevice: true })
        {
            _newBelow = 0;
            PaintNewBelow();
            return;
        }

        // Open 结尾的 Raise 在同一次派发周期里就把整屏画完了，所以此刻四段都记过账了：
        // 到这里为止的墙钟扣掉它们，剩下的那截就是取数（会话点查、一页消息、本地已读）
        var painted = clock.ElapsedMilliseconds;
        // 换一屏就是新的一屏，上一屏攒的"新消息"数带走没意义
        SnapToBottom();
        AppLog.ConversationSwitched(_rows?.Count ?? 0,
            Math.Max(0, painted - _switchListMs - _switchBuildMs - _switchMeasureMs),
            _switchListMs, _switchBuildMs, _switchMeasureMs, clock.ElapsedMilliseconds);
    }

    // ---- 引擎状态 ---------------------------------------------------------------------------------

    private void OnEngineState(SyncState state)
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(() => ApplyEngineState(state));
            return;
        }

        ApplyEngineState(state);
    }

    /// <summary>帧落库但游标原地：状态没变，重画一屏照旧走同一条 ApplyEngineState。</summary>
    private void OnEngineMessageApplied()
    {
        if (!Dispatcher.CheckAccess())
        {
            Dispatcher.BeginInvoke(OnEngineMessageApplied);
            return;
        }

        if (_engine is not null) ApplyEngineState(_engine.State);
    }

    private void ApplyEngineState(SyncState state)
    {
        StatusText.Text = MainModel.DescribeState(state);
        // 正文只说"离线/异常"两字，原因挂在悬停上——菜单 60px 宽，一整句会把这一栏撑成字墙
        StatusArea.ToolTip = MainModel.StateDetail(state);
        // 点与字同色：在线绿 / 连接中蓝 / 断链橙 / 要人处理的红 / 没启动灰，扫一眼就知道该不该管
        var token = MainModel.StateToken(state);
        StatusDot.Fill = BrushOf(token);
        StatusText.Foreground = BrushOf(token);
        StatusDot.Visibility = Visibility.Visible;
        // 健康时只留一颗绿点：一行"在线"在 60px 宽的一栏里每次扫过都是零信息量，
        // 异常（连接中/离线/要人处理）才把两个字放出来；悬停提示两种状态都保留
        StatusText.Visibility = MainModel.ShowsStateText(state) ? Visibility.Visible : Visibility.Collapsed;
        // 帧落库后引擎会把 Online 的游标往前推，所以"有新消息"到这里就是"重取当前会话那一批 + 重画"。
        // 不重取的话新消息只进库不进屏——它正是 §9.3 那句"当前会话内来新消息要跟着滚到底"的前提
        var landed = _model.Reload();
        // 前台正看着这条会话：新消息已经在屏上，引擎那边按同一份快照不弹，已读在这里跟着走
        // （写库游标 + 通知中心那一组收掉）；红点与别端清除都从这一句开始
        if (landed > 0 && _watched is not null) _model.MarkSelectedRead();
        // 贴在底部就跟着滚到底、不数；正在往上翻历史才把这几种落进来（§9.3 的两条分支）
        if (_stuckToBottom) _newBelow = 0;
        else _newBelow += landed;
        // 会话表那趟查询走线程池，抬回来再画这一屏；帧连发时旧的那趟靠代数自己作废。
        // 落底跟着那一趟走（见 RefreshAfterFrameAsync）：先滚再画等于滚了个旧的底
        _ = RefreshAfterFrameAsync();
    }

    /// <summary>点胶囊：回到底部，顺带清掉攒下的计数。</summary>
    private void OnNewBelowClicked(object sender, RoutedEventArgs e) => SnapToBottom();

    // ---- 滚动与栏宽 -------------------------------------------------------------------------------

    private ScrollViewer? _scroller;

    private ItemsPresenter? _presenter;

    /// <summary>
    /// 时间线那根滚动条。虚拟化要求 ScrollViewer 就是 <see cref="ItemsControl"/> 的宿主，
    /// 于是它被搬进了控件模板，只能等模板套上再按名字取；还没布局过时给 null，几处调用都只是"没得滚"。
    /// </summary>
    private ScrollViewer? TimelineScroll
    {
        get
        {
            if (_scroller is not null) return _scroller;
            Timeline.ApplyTemplate();
            return _scroller = Timeline.Template?.FindName("TimelineScroll", Timeline) as ScrollViewer;
        }
    }

    /// <summary>
    /// 消息列那一层（模板里的 <see cref="ItemsPresenter"/>）。滚动条要贴对话区右边，消息列又要靠左、
    /// 宽度钉在 <see cref="MainModel.BubbleMaxWidth"/> 那一档，这两件事只能分开：ScrollViewer 铺满，
    /// 列宽由 <see cref="ApplyPaneWidth"/> 写到这一层。
    /// </summary>
    private ItemsPresenter? TimelinePresenter
    {
        get
        {
            if (_presenter is not null) return _presenter;
            Timeline.ApplyTemplate();
            return _presenter = Timeline.Template?.FindName("TimelinePresenter", Timeline) as ItemsPresenter;
        }
    }

    /// <summary>
    /// 滚轮统一在这一层滚，不让它继续往气泡里钻。气泡正文的 <c>FlowDocumentScrollViewer</c> 内部
    /// 还有一层 ScrollViewer：滚动条虽然关了，滚轮事件仍然先被它吃掉，指针停在正文上就"不跟手"。
    /// 一次滚多少跟系统设置走（Windows 默认 3 行），一行按正文的两倍行高算——按名义行高滚，
    /// 一格只挪半条气泡，看起来就像没动。
    /// </summary>
    private void OnTimelinePreviewMouseWheel(object sender, MouseWheelEventArgs e)
    {
        var scroller = TimelineScroll;
        if (scroller is null || e.Delta == 0) return;

        var lines = SystemParameters.WheelScrollLines;
        // -1 是系统里的"一次滚一屏"；0 表示系统关了滚轮，聊天窗口不该因此变成滚不动
        var step = lines < 0
            ? Math.Max(1, scroller.ViewportHeight - WheelLineHeight)
            : Math.Max(1, lines) * WheelLineHeight;
        var target = scroller.VerticalOffset - e.Delta / 120.0 * step;
        scroller.ScrollToVerticalOffset(Math.Clamp(target, 0, scroller.ScrollableHeight));
        e.Handled = true;
    }

    private const double WheelLineHeight = 40;

    private void OnTimelineScrollChanged(object sender, ScrollChangedEventArgs e)
    {
        var scroller = TimelineScroll;
        if (scroller is null) return;
        // 冒泡上来的还有气泡正文里那几个自己的 ScrollViewer（每颗都报 ext==vh==46），
        // 照单全收就会把它们的"高度变化"一笔笔加到时间线的偏移上。只认时间线自己那根
        if (!ReferenceEquals(e.OriginalSource, scroller)) return;

        // 补页那几帧是在给这一屏重新找位置，不是用户在滚：每长高多少就把偏移推多少，
        // 盯着的那一条才留在原地。这一段里"到顶了"和"贴不贴底"都不作数
        if (_holding)
        {
            scroller.ScrollToVerticalOffset(scroller.VerticalOffset + e.ExtentHeightChange);
            return;
        }

        _stuckToBottom = scroller.ScrollableHeight - scroller.VerticalOffset <= 1;
        // 用户自己滚回到底了：胶囊那句"3 条新消息"已经过时，屏幕上正看着的就是最新的一条
        if (_stuckToBottom && _newBelow > 0)
        {
            _newBelow = 0;
            PaintNewBelow();
        }

        // 这一屏还没摆好就先别翻页：虚拟化面板在首次布局时偏移本来就是 0，那不是"用户翻到顶了"
        if (!_timelineSettled) return;
        // 筛着日期时这一屏没有接续翻页：滚到顶就停住，再往上没有东西可补
        if (_model.IsDateFiltered) return;
        if (e.VerticalOffset > 0 || e.ExtentHeight <= e.ViewportHeight) return;
        var first = FirstRealized(scroller);
        if (first is null) return;

        // 旗子要在补页**之前**降下来：插进去那一下随即就会长出高度并回抛 ScrollChanged，
        // 那几帧正是要靠它把偏移跟着推下去的
        _holding = true;
        if (!_model.LoadEarlier())
        {
            _holding = false;
            // 本地 7 天窗口已经翻到沿：接着向服务端要下一页。锚点照旧取屏上第一条，
            // 那一页晚回来时靠它把这行留在原位
            if (_model.CanFetchOlder) _ = LoadOlderFromServerAsync(first.Value.Item, first.Value.Top);
            return;
        }

        // 已经开始往回翻历史了，怎么算都不在底部
        _stuckToBottom = false;
        _ = HoldAnchorAsync(first.Value.Item, first.Value.Top);
    }

    /// <summary>
    /// 服务端那一路补历史：取回一页后按同一套锚点机制把用户正看着的那一行留在原位。
    /// 等网络的那段时间不占 <see cref="_holding"/>——用户想接着滚就该让他滚。
    /// </summary>
    private async Task LoadOlderFromServerAsync(MessageItem? anchor = null, double anchorTop = 0)
    {
        if (_fetchingOlder || !_model.CanFetchOlder) return;
        _fetchingOlder = true;
        try
        {
            var loaded = await _model.FetchOlderAsync();
            if (!loaded) return;
            if (anchor is null)
            {
                Refresh();
                return;
            }

            _holding = true;
            Refresh();
            await HoldAnchorAsync(anchor, anchorTop);
        }
        finally
        {
            _fetchingOlder = false;
        }
    }

    /// <summary>7 天窗口上沿之后的那一页：§5.2 的 before 接口，拉回来的行只交给这一屏，不落库。</summary>
    private async Task<OlderHistoryPage?> FetchOlderFromServer(string channelNo, string senderId,
        long beforeSeq, CancellationToken ct)
    {
        if (_client is null) return null;
        var page = await _client.BeforeAsync(Identity(), beforeSeq, channelNo, senderId, ct: ct);
        var rows = new List<MessageRow>(page.Messages.Count);
        foreach (var frame in page.Messages)
        {
            var (width, height) = MediaSlot.SingleImageSize(frame.Media ?? Array.Empty<MediaSlot>());
            rows.Add(new MessageRow(frame.Id, frame.Seq, frame.ChannelNo, frame.SenderId, frame.Type,
                frame.Title, frame.Summary, frame.Content, frame.Level, frame.Url, frame.MediaStatus,
                frame.Media?.Count ?? 0, frame.CreatedAt, frame.SenderAvatar, frame.Truncated,
                width, height));
        }

        return new OlderHistoryPage(rows, page.HasMore);
    }

    private void OnOlderNoticeClicked(object sender, RoutedEventArgs e) =>
        _ = LoadOlderFromServerAsync();

    /// <summary>
    /// 屏上第一条真的排出来的消息，连同它在视口里的纵坐标——补页之后要把它放回这个高度。
    /// 只认消息：日期头的位置是"这一天从哪开始"算出来的，它本来就该跟着新的历史留在最上面。
    /// </summary>
    private (MessageItem Item, double Top)? FirstRealized(ScrollViewer scroller)
    {
        for (var i = 0; i < Timeline.Items.Count; i++)
        {
            if (Timeline.Items[i] is not MessageItem item) continue;
            if (Timeline.ItemContainerGenerator.ContainerFromIndex(i) is not FrameworkElement row) continue;
            return (item, row.TranslatePoint(new Point(0, 0), scroller).Y);
        }

        return null;
    }

    /// <summary>按消息号找回那一行的容器：这一行自己的数据会变（补进来的新消息可能把它那条时间戳吃掉），
    /// 所以记录本身认不出来，能认的只有 <see cref="MessageItem.MsgId"/>。</summary>
    private FrameworkElement? RowOf(string msgId)
    {
        for (var i = 0; i < Timeline.Items.Count; i++)
        {
            if (Timeline.Items[i] is MessageItem m && m.MsgId == msgId
                && Timeline.ItemContainerGenerator.ContainerFromIndex(i) is FrameworkElement row)
            {
                return row;
            }
        }

        return null;
    }

    /// <summary>
    /// 插在头部的那些行是分批量出来的：一次 <see cref="ScrollChangedEventArgs.ExtentHeightChange"/>
    /// 只报一小截（先报估出来的一行，隔几轮才报整页），所以补一次就收工的话，
    /// 真正的增高会落在旗子已经降下之后。这里在 <see cref="_holding"/> 期间等布局走稳，
    /// 再按锚点那一行在视口里的实际高度校掉残差——长得不是"要高出来那一段"的部分（比如某一行
    /// 的高度自己变了）只有靠它才量得准。
    /// 连着几轮"既没长高、锚点也没动"才收旗：面板把估值换成实测值时总高度可以不变，但位置会挪。
    /// </summary>
    private async Task HoldAnchorAsync(MessageItem anchor, double anchorTop)
    {
        try
        {
            var quiet = 0;
            for (var round = 0; round < 12 && quiet < 3; round++)
            {
                await Dispatcher.Yield(DispatcherPriority.Loaded);
                var scroller = TimelineScroll;
                if (scroller is null) return;
                if (RowOf(anchor.MsgId) is not { } row)
                {
                    quiet++;
                    continue;
                }

                var moved = row.TranslatePoint(new Point(0, 0), scroller).Y - anchorTop;
                if (Math.Abs(moved) < 0.5)
                {
                    quiet++;
                    continue;
                }

                quiet = 0;
                scroller.ScrollToVerticalOffset(scroller.VerticalOffset + moved);
            }
        }
        finally
        {
            _holding = false;
        }
    }

    /// <summary>换一屏（打开会话、切会话、点胶囊）：回到最新一条，上一屏的"新消息"数不带过来。</summary>
    private void SnapToBottom()
    {
        _stuckToBottom = true;
        _newBelow = 0;
        _timelineSettled = false;
        PaintNewBelow();
        _ = ScrollToBottomAsync(force: true);
    }

    /// <summary>
    /// 滚到底。<paramref name="force"/> 是"换了一屏、必须落底"；不带它时只在用户本来就贴在底部才跟。
    /// 必须等布局走完：虚拟化面板在排之前连 extent 都没有，当场滚只会滚到一个还不存在的底。
    /// 而它的 extent 又是估出来的——真把最后几行生成出来高度还会再变一次，所以落底之后要再补一次。
    /// </summary>
    private async Task ScrollToBottomAsync(bool force = false)
    {
        await Dispatcher.Yield(DispatcherPriority.Loaded);
        var scroller = TimelineScroll;
        if (scroller is null) return;
        if (!force && !_stuckToBottom) return;
        for (var attempt = 0; attempt < 2; attempt++)
        {
            scroller.ScrollToEnd();
            await Dispatcher.Yield(DispatcherPriority.Loaded);
        }

        _timelineSettled = true;
    }

    /// <summary>§8.1 的窄窗口退化单栏：判定与数值都由模型算（<see cref="MainModel.PaneLayoutFor"/>），
    /// 这里只把结果抄到四列上。列表列的 Min/Max 也必须一起抄——只抄 Width，
    /// XAML 里的 <c>MinWidth=200</c> 会把"已经收成 0"的列表夹回 200 像素。</summary>
    private void ApplyPaneWidth()
    {
        // 还没布局过就没有"窗口宽度"可言，此时别把上限算成 0 把整条时间线挤没
        if (ActualWidth <= 0) return;

        var layout = MainModel.PaneLayoutFor(ActualWidth, _model.Selected is not null, _listWidth);
        BackButton.Visibility = layout.Narrow ? Visibility.Visible : Visibility.Collapsed;

        var columns = Body.ColumnDefinitions;
        columns[0].Width = WidthOf(layout.Menu);
        columns[1].Width = WidthOf(layout.List);
        columns[1].MinWidth = layout.ListMinWidth;
        columns[1].MaxWidth = layout.ListMaxWidth;
        columns[2].Width = WidthOf(layout.Splitter);
        columns[3].Width = WidthOf(layout.Conversation);
        // 列宽钉在消息列那一层而不是整个时间线：整条控件铺满对话区，滚动条才贴右边。
        // 钉成固定的 Width 而不是 MaxWidth：条目的宽度只跟"这一屏生成了哪几行"有关，
        // 让消息列按内容收的话，宽气泡滚出视口就会被回收，整列随之收窄——日期头跟着跳。
        // 气泡自己仍是靠左收在字上（BubbleView 里那颗 Border 是 Left 对齐），列宽不会把它拉长。
        if (TimelinePresenter is { } presenter)
            presenter.Width = MainModel.BubbleMaxWidth(layout.RightPaneWidth, layout.Narrow);
    }

    private static GridLength WidthOf(MainModel.ColumnPlan plan) =>
        plan.Star ? new GridLength(1, GridUnitType.Star) : new GridLength(plan.Width);

    // ---- 渲染用的小工具 ---------------------------------------------------------------------------

    /// <summary>这一条消息的图位：没图就不占位，有图才挂 <see cref="MediaStrip"/>。
    /// 这里只<b>摆好格子</b>，取字节要等那一格被装载（<see cref="MediaStrip"/> 的 <c>MediaSlot</c>）——
    /// 切会话重建整条时间线，一次刷新里发几百个请求正是卡顿的一半来源。
    /// 缩略图与大图是两次请求：§4.5 的 <c>size=thumb</c> 是服务端降过级的产物，点开时不能拿它放大充数。
    /// 库里那条消息的原图宽高一起递过去：单图那一格因此在字节之前就是最终高度，字节回来不再把整行撑一遍。</summary>
    private UIElement? MediaOf(MessageItem item, MarkdownStyle style) => item.MediaCount <= 0
        ? null
        : MediaStrip.Build(item.MediaCount,
            idx => _media.ImageAsync(Identity(), item.MsgId, idx, true), style,
            idx => _media.ImageAsync(Identity(), item.MsgId, idx, false),
            item.MediaW, item.MediaH);

    /// <summary>只放行 http/https：正文是第三方推进来的，不能让它递一个 <c>file:</c> 或 <c>\\share</c> 过来。</summary>
    private void OpenLink(string url)
    {
        if (!url.StartsWith("http://", StringComparison.OrdinalIgnoreCase)
            && !url.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) return;
        try
        {
            // UseShellExecute 才能把链接交给"系统默认浏览器"：自己拼浏览器可执行文件是给自己找麻烦
            Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true });
        }
        catch (Exception)
        {
            // 没有默认浏览器、或那个协议本机没人认领：这条链接就在这儿停住，不弹一个吓人的错
        }
    }

    private Brush BrushOf(string key) => TryFindResource(key) as Brush ?? Brushes.Transparent;

    private static ConversationItem? Find(IReadOnlyList<ConversationItem> items, string channelNo, string senderId)
    {
        foreach (var item in items)
        {
            if (item.ChannelNo == channelNo && item.SenderId == senderId) return item;
        }

        return null;
    }
}
