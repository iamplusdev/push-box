using System.IO;
using System.Text.Json;
using PushBox.Windows.Themes;
using PushBox.Windows.Update;

namespace PushBox.Windows.Settings;

/// <summary>
/// §8.1/§7.4 的 PC 侧偏好：通知总开关、静默时段、关窗行为、开机自启。
///
/// 落成 record 而不是类，是因为改一项就是 <c>settings with { QuietEnabled = true }</c>——
/// 托盘菜单、Toast 决策、引擎都在读同一个实例，原地改字段会让"上一次读到的值"变成别名。
///
/// 它和 <see cref="Data.IdentityStore"/> 分文件放是有意的：身份那一份要 DPAPI 绑用户，
/// 这一份全是可公开的行为开关，坏了不该让人进不了应用（读不出来就退回默认值）。
/// </summary>
public sealed record ClientSettings
{
    /// <summary>一天的分钟数，静默时段的起止都取整到它。</summary>
    public const int MinutesPerDay = 24 * 60;

    /// <summary>§7.4 的默认窗口：22:00–08:00，跨午夜。</summary>
    public const int DefaultQuietStart = 22 * 60;

    public const int DefaultQuietEnd = 8 * 60;

    /// <summary>通知总开关（Android 的 notificationsEnabled）：关掉照常入库，只是一条通知都不发。</summary>
    public bool NotificationsEnabled { get; init; } = true;

    /// <summary>§7.4 静默时段：默认关，和 Android 一致——没人希望装完就发现自己半夜被静音。</summary>
    public bool QuietEnabled { get; init; }

    /// <summary>起点，距 0 点的分钟数。允许大于终点（跨午夜），判定见 <see cref="Notify.AlertPolicy.InQuietWindow"/>。</summary>
    public int QuietStartMinute { get; init; } = DefaultQuietStart;

    public int QuietEndMinute { get; init; } = DefaultQuietEnd;

    /// <summary>§8.1 开机自启：<c>HKCU\...\Run</c>。默认<b>关</b>，托盘菜单里勾上才写注册表。
    /// 之所以不像 Android 那样默认开：开发时从 <c>bin\Debug</c> 跑起来的实例也会被写进启动项，
    /// 而那条目在正式安装（W15 的 Inno Setup）之后还指着旧路径，属于自己给自己埋雷。</summary>
    public bool AutoStartEnabled { get; init; }

    /// <summary>§8.1：关闭按钮 = 最小化到托盘；关掉它就是"点关闭直接退出"。</summary>
    public bool CloseToTray { get; init; } = true;

    /// <summary>D32：冷启动是否静默查一次 GitHub 更新。默认<b>开</b>——查到也只弹一个确认框，
    /// 点"下载并安装"才动手，绝不自动下、自动装。关掉它只是不再主动查，设置里的「检查更新」按钮不受影响。</summary>
    public bool AutoCheckUpdate { get; init; } = true;

    /// <summary>主题三档（默认跟随系统）。存成 <c>"system"/"light"/"dark"</c>：手改 settings.json 也看得懂。</summary>
    public ThemeChoice Theme { get; init; } = ThemeChoice.System;

    /// <summary>
    /// 更新包下载走哪条网络（默认跟随系统）。存在这儿而不是只活在更新确认框里：
    /// "这台机器上要挂代理才能下 GitHub"是机器的属性，下一次升级还得用同一档。
    /// </summary>
    public UpdateProxyMode UpdateProxy { get; init; } = UpdateProxyMode.System;

    /// <summary>自定义那一档的地址（<c>127.0.0.1:7890</c>）。写歪了不改档位，下载时按系统那一条走。</summary>
    public string UpdateProxyAddress { get; init; } = "";

    /// <summary>
    /// 更新走哪个源（默认自动回退）。没有代理软件时直连 GitHub 常常连不上：自动回退先直连，
    /// 失败后依次试内置镜像（<see cref="Update.UpdateSource.BuiltInMirrors"/>），两者都只影响更新流量。
    /// </summary>
    public UpdateSourceMode UpdateSource { get; init; } = UpdateSourceMode.Auto;

    /// <summary>自定义镜像前缀（<c>gh-proxy.com</c>）；拼法是前缀 + 原始 URL。填歪了按自动回退走，不拦检查。</summary>
    public string UpdateSourcePrefix { get; init; } = "";

    /// <summary>
    /// 主窗几何（<c>Views.WindowGeometry</c> 的五个数）。用可空是因为"没记过"和"记成 0,0"含义不同：
    /// 前者该走默认尺寸再夹工作区，后者是用户真的把窗口拖到了左上角。五项要么都有、要么都没有，
    /// 恢复时缺一项就整体按没记过处理（见 <c>App.GeometryOf</c>）。
    /// </summary>
    public double? WindowLeft { get; init; }

    public double? WindowTop { get; init; }

    public double? WindowWidth { get; init; }

    public double? WindowHeight { get; init; }

    /// <summary>会话列表那一栏的宽度：用户拖过手柄就记下来，下次开窗仍是他拖到的值。</summary>
    public double? ListWidth { get; init; }

    public bool WindowMaximized { get; init; }

    public static readonly ClientSettings Defaults = new();

    /// <summary>与 pushbox.db / identity.json 同目录（§8.1），测试注入临时目录。</summary>
    public static string FilePathIn(string? directory = null) =>
        Path.Combine(directory ?? Data.IdentityStore.DefaultDirectory, "settings.json");

    public ClientSettings WithQuietWindow(bool enabled, int startMinute, int endMinute) => this with
    {
        QuietEnabled = enabled,
        QuietStartMinute = ClampMinute(startMinute),
        QuietEndMinute = ClampMinute(endMinute)
    };

    /// <summary>越界只回绕不报错：起止是用户拖出来的数字，为一个 25:00 把整份设置丢掉不值得。</summary>
    public static int ClampMinute(int minute) =>
        minute < 0 ? 0 : minute >= MinutesPerDay ? MinutesPerDay - 1 : minute;

    /// <summary>
    /// 读盘。文件不在/不是合法 JSON/字段类型不对，一律回默认值而不是抛——
    /// 首启时这个文件本来就不存在，而一次手改坏了 settings.json 不该让托盘起不来。
    /// </summary>
    public static ClientSettings Load(string? directory = null)
    {
        var path = FilePathIn(directory);
        if (!File.Exists(path)) return Defaults;

        JsonElement root;
        try
        {
            root = JsonDocument.Parse(File.ReadAllText(path)).RootElement;
        }
        catch (Exception e) when (e is JsonException or IOException or UnauthorizedAccessException
                                 or System.Text.DecoderFallbackException)
        {
            return Defaults;
        }

        if (root.ValueKind != JsonValueKind.Object) return Defaults;
        return new ClientSettings
        {
            NotificationsEnabled = Bool(root, "notifications_enabled", Defaults.NotificationsEnabled),
            QuietEnabled = Bool(root, "quiet_enabled", Defaults.QuietEnabled),
            QuietStartMinute = ClampMinute(Int(root, "quiet_start_minute", Defaults.QuietStartMinute)),
            QuietEndMinute = ClampMinute(Int(root, "quiet_end_minute", Defaults.QuietEndMinute)),
            AutoStartEnabled = Bool(root, "auto_start", Defaults.AutoStartEnabled),
            CloseToTray = Bool(root, "close_to_tray", Defaults.CloseToTray),
            AutoCheckUpdate = Bool(root, "auto_check_update", Defaults.AutoCheckUpdate),
            Theme = ThemeOf(root),
            UpdateProxy = ProxyModeOf(root),
            UpdateProxyAddress = Text(root, "update_proxy_address"),
            UpdateSource = SourceModeOf(root),
            UpdateSourcePrefix = Text(root, "update_source_prefix"),
            WindowLeft = Number(root, "window_left"),
            WindowTop = Number(root, "window_top"),
            WindowWidth = Number(root, "window_width"),
            WindowHeight = Number(root, "window_height"),
            ListWidth = Number(root, "list_width"),
            WindowMaximized = Bool(root, "window_maximized", Defaults.WindowMaximized)
        };
    }

    /// <summary>整份覆盖写：文件小到不值得增量改，且崩溃在半路只会退成默认值，不会退成半新半旧。</summary>
    public void Save(string? directory = null)
    {
        var path = FilePathIn(directory);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, JsonSerializer.Serialize(new Dictionary<string, object?>
        {
            ["v"] = 1,
            ["notifications_enabled"] = NotificationsEnabled,
            ["quiet_enabled"] = QuietEnabled,
            ["quiet_start_minute"] = QuietStartMinute,
            ["quiet_end_minute"] = QuietEndMinute,
            ["auto_start"] = AutoStartEnabled,
            ["close_to_tray"] = CloseToTray,
            ["auto_check_update"] = AutoCheckUpdate,
            ["theme"] = ThemeKey(Theme),
            ["update_proxy"] = ProxyKey(UpdateProxy),
            ["update_proxy_address"] = UpdateProxyAddress,
            ["update_source"] = SourceKey(UpdateSource),
            ["update_source_prefix"] = UpdateSourcePrefix,
            // 没记过时写 null：读回来还是 null，不会被当成"窗口在 (0,0)"或"列宽 0"
            ["window_left"] = WindowLeft,
            ["window_top"] = WindowTop,
            ["window_width"] = WindowWidth,
            ["window_height"] = WindowHeight,
            ["list_width"] = ListWidth,
            ["window_maximized"] = WindowMaximized
        }));
    }

    /// <summary>逐字段挑：不认识的值（包括 null、字符串、缺项）都回默认，而不是把整份设置作废。</summary>
    private static bool Bool(JsonElement root, string name, bool fallback) =>
        root.TryGetProperty(name, out var v) && v.ValueKind switch
        {
            JsonValueKind.True => true,
            JsonValueKind.False => false,
            _ => fallback
        };

    private static int Int(JsonElement root, string name, int fallback) =>
        root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var n)
            ? n
            : fallback;

    /// <summary>缺项、拼错、旧版本写的别的词都回"跟随系统"——不为一行主题把整份设置作废。</summary>
    private static ThemeChoice ThemeOf(JsonElement root)
    {
        var text = root.TryGetProperty("theme", out var v) && v.ValueKind == JsonValueKind.String
            ? v.GetString()?.Trim().ToLowerInvariant()
            : null;
        return text switch
        {
            "light" => ThemeChoice.Light,
            "dark" => ThemeChoice.Dark,
            _ => ThemeChoice.System
        };
    }

    /// <summary>认不出、缺项、旧版本写的别的词都回"跟随系统"——那是没被人动过的那一档。</summary>
    private static UpdateProxyMode ProxyModeOf(JsonElement root)
    {
        var text = Text(root, "update_proxy").Trim().ToLowerInvariant();
        return text switch
        {
            "direct" => UpdateProxyMode.Direct,
            "custom" => UpdateProxyMode.Custom,
            _ => UpdateProxyMode.System
        };
    }

    private static string ProxyKey(UpdateProxyMode mode) => mode switch
    {
        UpdateProxyMode.Direct => "direct",
        UpdateProxyMode.Custom => "custom",
        _ => "system"
    };

    /// <summary>认不出、缺项都回"自动回退"——那是没被人动过、也最可能救回一次检查的那一档。</summary>
    private static UpdateSourceMode SourceModeOf(JsonElement root)
    {
        var text = Text(root, "update_source").Trim().ToLowerInvariant();
        return text switch
        {
            "direct" => UpdateSourceMode.Direct,
            "custom" => UpdateSourceMode.Custom,
            _ => UpdateSourceMode.Auto
        };
    }

    private static string SourceKey(UpdateSourceMode mode) => mode switch
    {
        UpdateSourceMode.Direct => "direct",
        UpdateSourceMode.Custom => "custom",
        _ => "auto"
    };

    private static string Text(JsonElement root, string name) =>
        root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String
            ? v.GetString() ?? ""
            : "";

    private static string ThemeKey(ThemeChoice theme) => theme switch
    {
        ThemeChoice.Light => "light",
        ThemeChoice.Dark => "dark",
        _ => "system"
    };

    /// <summary>几何那五项没有默认值：读不到就是"没记过"，而不是回落到某个写死的坐标。</summary>
    private static double? Number(JsonElement root, string name) =>
        root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var d)
            ? d
            : null;
}
