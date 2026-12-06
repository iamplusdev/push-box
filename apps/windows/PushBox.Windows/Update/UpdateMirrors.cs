using System;
using System.Collections.Generic;
using System.Linq;

namespace PushBox.Windows.Update;

/// <summary>
/// 一条镜像的写法。模板里放且只放一个占位符：
/// <c>{url}</c> 展开成完整地址（gh-proxy 这类前缀转发），
/// <c>{path}</c> 展开成 github.com 之后的路径（bgithub 这类换主机名、gitclone 这类加前缀的写法）。
///
/// <see cref="ForApi"/> 只对 <c>{url}</c> 模板有意义：查更新走的是 api.github.com，
/// ghfast 这类只代理 assets 的服务接不住那条接口，测速时不该把它算进检查候选。
/// </summary>
public sealed record UpdateMirror(
    string Id,
    string Name,
    string Template,
    bool ForApi,
    bool Enabled,
    string Note = "")
{
    public const string UrlToken = "{url}";
    public const string PathToken = "{path}";

    private const string GitHubPrefix = "https://github.com/";

    private const string SampleAsset =
        "https://github.com/iamplusdev/push-box/releases/download/windows-v1.0.0/PushBox-Setup-1.0.0-win-x64.exe";

    public bool UsesPath => Value.Contains(PathToken, StringComparison.Ordinal);

    public bool UsesUrl => Value.Contains(UrlToken, StringComparison.Ordinal);

    /// <summary>能不能接检查那条 api.github.com：只认完整 URL 模板，路径换主机之后 api 已经不在原地了。</summary>
    public bool ApiCapable => ForApi && UsesUrl && !UsesPath;

    private string Value => (Template ?? "").Trim();

    public string? Expand(string url)
    {
        var template = Value;
        var hasUrl = template.Contains(UrlToken, StringComparison.Ordinal);
        var hasPath = template.Contains(PathToken, StringComparison.Ordinal);
        if (hasUrl == hasPath) return null;
        if (hasUrl) return template.Replace(UrlToken, url, StringComparison.Ordinal);

        var path = PathOf(url);
        return path == null ? null : template.Replace(PathToken, path, StringComparison.Ordinal);
    }

    /// <summary>github.com 之后的路径（含 owner/repo/…）；别的站点没有这条"路径"可换，返回 null。</summary>
    public static string? PathOf(string url) =>
        url.StartsWith(GitHubPrefix, StringComparison.OrdinalIgnoreCase)
            ? url[GitHubPrefix.Length..]
            : null;

    /// <summary>
    /// 自定义前缀归一成 <c>https://host/</c>：允许只填域名，斜杠带不带都行。
    /// 必须解析出带点的主机名——把 "7890" 拼进去只会得到一个指向陌生主机的地址。
    /// </summary>
    public static string? NormalizePrefix(string? prefix)
    {
        var value = (prefix ?? "").Trim();
        if (value.Length == 0) return null;
        // 光一串数字（"7890"）既不像主机也不该被 Uri 当成 IP 收下——先挡在归一之前
        if (!value.Contains('.') && !value.Contains(':')) return null;
        if (!value.Contains("://", StringComparison.Ordinal)) value = "https://" + value;
        if (!value.EndsWith("/", StringComparison.Ordinal)) value += "/";
        return Uri.TryCreate(value, UriKind.Absolute, out var uri)
               && (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps)
               && uri.Host.Contains('.')
            ? value
            : null;
    }

    /// <summary>旧设置里的"自定义镜像"落成一条列表项；前缀写歪时保留原文但禁用，让检查还能走直连。</summary>
    public static UpdateMirror Custom(string prefix)
    {
        var raw = (prefix ?? "").Trim();
        var normalized = NormalizePrefix(raw);
        return new UpdateMirror("custom", "自定义镜像",
            (normalized ?? raw) + UrlToken, true, normalized != null,
            normalized == null ? "前缀写法无效" : "");
    }

    /// <summary>
    /// 模板能不能真的展开成一条 http(s) 地址。检查设置页的输入与读取旧文件都走这里，
    /// 免得两处对"什么算合法"各说各话。
    /// </summary>
    public static bool IsValidTemplate(string? template, bool forApi, out string error)
    {
        var value = (template ?? "").Trim();
        if (value.Length == 0)
        {
            error = "请填写镜像地址";
            return false;
        }

        var hasUrl = value.Contains(UrlToken, StringComparison.Ordinal);
        var hasPath = value.Contains(PathToken, StringComparison.Ordinal);
        if (hasUrl == hasPath)
        {
            error = "模板里要有一个 {url} 或 {path}";
            return false;
        }

        var stripped = value.Replace(UrlToken, "", StringComparison.Ordinal)
            .Replace(PathToken, "", StringComparison.Ordinal);
        if (stripped.Contains('{') || stripped.Contains('}'))
        {
            error = "只支持 {url} 和 {path} 两种占位符";
            return false;
        }

        if (forApi && hasPath)
        {
            error = "{path} 模板不能用来查更新接口";
            return false;
        }

        var probe = new UpdateMirror("check", "check", value, forApi, true);
        if (!IsHttpUrl(probe.Expand(SampleAsset)))
        {
            error = "展开后不是有效的 http(s) 地址";
            return false;
        }

        if (forApi && !IsHttpUrl(probe.Expand(UpdateClient.ReleasesUrl)))
        {
            error = "展开后查不了更新接口";
            return false;
        }

        error = "";
        return true;
    }

    private static bool IsHttpUrl(string? text) =>
        Uri.TryCreate(text, UriKind.Absolute, out var uri)
        && (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps)
        && uri.Host.Contains('.');
}

public static class UpdateMirrors
{
    /// <summary>
    /// 内置清单：六个名字都摆出来，接不住发布包或根本不是代理的那两条默认禁用——
    /// 用户看得到它们存在，也知道为什么没参与测速。顺序只是并列展示的顺序，
    /// 真正常用哪条由每次并发测速决定。
    /// </summary>
    public static IReadOnlyList<UpdateMirror> Defaults { get; } = new[]
    {
        new UpdateMirror("gh-proxy", "gh-proxy.com", "https://gh-proxy.com/{url}", true, true),
        new UpdateMirror("ghfast", "ghfast.top", "https://ghfast.top/{url}", false, true),
        new UpdateMirror("ghproxy-net", "ghproxy.net", "https://ghproxy.net/{url}", true, true),
        new UpdateMirror("bgithub", "bgithub.xyz", "https://bgithub.xyz/{path}", false, true),
        new UpdateMirror("gitclone", "gitclone.com", "https://gitclone.com/github.com/{path}", false, false,
            "只代理 git clone，不代理发布包"),
        new UpdateMirror("akams", "github.akams.cn", "https://github.akams.cn/{url}", false, false,
            "镜像导航站，不是代理前缀")
    }.AsReadOnly();

    public static IReadOnlyList<UpdateMirror> DirectOnlyDefaults { get; } =
        Defaults.Select(m => m with { Enabled = false }).ToArray().AsReadOnly();
}

/// <summary>一次检查/下载能用的一个具体地址。直连也占一格，好让测速和失败提示用同一套说法。</summary>
public sealed record UpdateCandidate(string Id, string Name, string Url, bool IsDirect);

/// <summary>
/// 设置页"测速"那一行：同一条源查更新与取安装包各测一次。
/// <see cref="ApiSupported"/> 为假表示这条模板本来就接不住 api.github.com（{path} 模板），不是失败。
/// </summary>
public sealed record SourceProbe(
    string Id,
    string Name,
    bool IsDirect,
    bool ApiSupported,
    bool ApiOk,
    long ApiMillis,
    string ApiError,
    bool AssetOk,
    long AssetMillis,
    string AssetError);

/// <summary>
/// 设置里那一份源口径。直连是一个开关，镜像是一张可增删改的表；
/// <see cref="Candidates"/> 只把<b>启用且展开得出来</b>的项交出去，顺序仅用于并列兜底。
/// 参数传 <c>null</c> 的调用方拿到的仍是"只直连"的老语义，不会凭空多打几次镜像。
/// </summary>
public sealed record UpdateSources(bool Direct = true, IReadOnlyList<UpdateMirror>? Mirrors = null)
{
    public static UpdateSources Default => new(true, UpdateMirrors.Defaults);

    public static UpdateSources DirectOnly => new(true, Array.Empty<UpdateMirror>());

    public IReadOnlyList<UpdateMirror> EffectiveMirrors => Mirrors ?? UpdateMirrors.Defaults;

    public IReadOnlyList<UpdateMirror> EnabledMirrors =>
        EffectiveMirrors.Where(m => m.Enabled).ToArray();

    public IReadOnlyList<UpdateCandidate> Candidates(string url, bool forApi)
    {
        var list = new List<UpdateCandidate>();
        if (Direct) list.Add(new UpdateCandidate("direct", "直连", url, true));

        foreach (var mirror in EffectiveMirrors)
        {
            if (!mirror.Enabled) continue;
            if (forApi && !mirror.ApiCapable) continue;
            var expanded = mirror.Expand(url);
            if (expanded == null) continue;
            // 两条模板展开成同一个地址时只留先出现的那条，免得测速把同一份流量算两次
            if (list.Any(c => string.Equals(c.Url, expanded, StringComparison.OrdinalIgnoreCase))) continue;
            list.Add(new UpdateCandidate(mirror.Id, mirror.Name, expanded, false));
        }

        return list;
    }
}
