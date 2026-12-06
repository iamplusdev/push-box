using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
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

    /// <summary>更新时允不允许走 GitHub 直连。默认开：没有代理软件时它常常连不上，但它是唯一不依赖第三方的路。</summary>
    public bool UpdateDirect { get; init; } = true;

    /// <summary>
    /// 更新镜像表（默认六条内置，可增删改）。只影响检查更新与下载安装包，不碰消息连接。
    /// 每次检查/下载会并发测速，选最快的一条；一小时内重复操作先走上次赢家。
    /// </summary>
    public IReadOnlyList<UpdateMirror> UpdateMirrors { get; init; } = Update.UpdateMirrors.Defaults;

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
        var (updateDirect, updateMirrors) = UpdateSourcesOf(root);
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
            UpdateDirect = updateDirect,
            UpdateMirrors = updateMirrors,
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
            ["update_direct"] = UpdateDirect,
            ["update_mirrors"] = UpdateMirrors.Select(m => new Dictionary<string, object?>
            {
                ["id"] = m.Id,
                ["name"] = m.Name,
                ["template"] = m.Template,
                ["for_api"] = m.ForApi,
                ["enabled"] = m.Enabled,
                ["note"] = m.Note
            }).ToList(),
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

    /// <summary>
    /// 新格式直接读 <c>update_direct</c> + <c>update_mirrors</c>；老格式只有三档
    /// <c>update_source</c>，按当时的语义翻过来：仅直连 = 关掉全部镜像，自定义 = 一条禁用直连的前缀镜像，
    /// 自动回退/缺项 = 内置默认表。迁移只发生在读盘这一侧，下次保存就写成新格式。
    /// </summary>
    private static (bool Direct, IReadOnlyList<UpdateMirror> Mirrors) UpdateSourcesOf(JsonElement root)
    {
        if (root.TryGetProperty("update_mirrors", out var array) && array.ValueKind == JsonValueKind.Array)
            return (Bool(root, "update_direct", true), MirrorsOf(array));

        var legacy = Text(root, "update_source").Trim().ToLowerInvariant();
        if (legacy == "direct")
            return (true, Update.UpdateMirrors.DirectOnlyDefaults);
        if (legacy == "custom")
        {
            var prefix = Text(root, "update_source_prefix");
            if (UpdateMirror.NormalizePrefix(prefix) is { } normalized)
                return (false, new[] { UpdateMirror.Custom(normalized) });
        }

        return (true, Update.UpdateMirrors.Defaults);
    }

    /// <summary>坏行只丢这一行，不把整张表退回默认；最多收 50 条，免得一份手改的文件把设置页撑爆。</summary>
    private static IReadOnlyList<UpdateMirror> MirrorsOf(JsonElement array)
    {
        var list = new List<UpdateMirror>();
        var ids = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var index = 0;
        foreach (var item in array.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.Object) continue;
            index++;

            var template = Text(item, "template").Trim();
            var id = Text(item, "id").Trim();
            if (id.Length == 0) id = "custom-" + index.ToString(System.Globalization.CultureInfo.InvariantCulture);
            while (!ids.Add(id))
                id += "-" + index.ToString(System.Globalization.CultureInfo.InvariantCulture);

            var name = Text(item, "name").Trim();
            if (name.Length == 0) name = "镜像 " + index.ToString(System.Globalization.CultureInfo.InvariantCulture);

            // {path} 换掉的是主机名，api.github.com 已经不在原地了：读盘时强制关掉，别让旧文件把它带进来
            var forApi = Bool(item, "for_api", false)
                         && template.Contains(UpdateMirror.UrlToken, StringComparison.Ordinal)
                         && !template.Contains(UpdateMirror.PathToken, StringComparison.Ordinal);

            list.Add(new UpdateMirror(id, name, template, forApi, Bool(item, "enabled", false), Text(item, "note")));
            if (list.Count >= 50) break;
        }

        return list;
    }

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
