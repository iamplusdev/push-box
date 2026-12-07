using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Media;
using PushBox.Windows.Logging;

namespace PushBox.Windows.Controls;

/// <summary>
/// 全仓唯一碰 <c>Emoji.Wpf</c> 的一页。WPF 的文本栈不认 COLR/CPAL、CBDT/CBLC、SVG 任何一类
/// 彩色字形表，<c>Font.UI</c> 里补不补 <c>Segoe UI Emoji</c> 都一样——字体回退早就命中它了，
/// 画出来的是真字形轮廓，只是单色（2026-10-26 离屏逐像素实测 chromatic=0）。
/// Emoji.Wpf 走的是另一条路：自己把系统 Segoe UI Emoji 的字形解成 Geometry，
/// 以 <c>EmojiInline : InlineUIContainer</c> 的形式插到 <see cref="Run"/> 旁边。
///
/// 两条实测出来的口径，改这里之前先看：
/// - <b>顺序不能反</b>：必须先 <c>Inlines.Add(run)</c> 再替换。反着来不抛异常，只是什么都不出
///   （替换要在 Run 有父集合时才能把兄弟节点插进去）。
/// - <b>只有这一个入口</b>：<c>SubstituteGlyphs(Run)</c> 认的是普通 <see cref="TextBlock"/>，
///   所以 <see cref="MarkdownView"/> 的返回类型没变，渲染层的断言照旧能拿 TextBlock。
///   包里那个 <c>Emoji.Wpf.TextBlock</c> 的 <c>Text</c> 是 <c>new</c> 出来的普通 CLR 属性、
///   不是依赖属性，XAML 里 <c>Text="{Binding …}"</c> 根本挂不上去（Binding 不能指向非 DP），
///   所以列表那半用的是下面自己写的 <see cref="EmojiTextBlock"/>。
/// </summary>
public static class EmojiText
{
    private static int _prewarmed;

    /// <summary>
    /// 把一个 TextBlock 里所有 Run 的 emoji 换成彩色字形。没有 emoji 的文本原样不动
    /// （不会多出 Inline），所以调用方不必自己先判。
    /// </summary>
    public static void Substitute(TextBlock block)
    {
        // 先 ToList：替换会往同一个集合里插 EmojiInline，边遍历边改会炸
        foreach (var run in block.Inlines.OfType<Run>().ToList()) Substitute(run);
    }

    /// <summary>
    /// 单个 Run 的替换。<see cref="MarkdownView"/> 要按内联样式挑着换（行内码与围栏代码块保持单色），
    /// 所以这一层也开着。替换失败只降级成单色，不让第三方解析器把渲染线程带崩。
    /// </summary>
    public static void Substitute(Run run)
    {
        // 没有 emoji 就不进去。库里那套走查是逐字符的 TextPointer 操作，一个都没命中时也要跑完
        // （实测一条 1200 字的正文 14ms，替换 0 次）。一屏十几条气泡各建两棵树，
        // 冷开一条会话就有 60ms 花在"扫一遍确认没有"——预筛之后这一笔降到 13ms
        if (!MatchesEmoji(run.Text)) return;

        // Emoji.Wpf 0.3.4 在同一 Run 里跨换行算 TextPointer 偏移会错位（2026-12-06 实测：
        // 第二行开头的 ✅ 被插了两次、第一行「4K」的「4」还被吃掉）。按行拆成多个 Run +
        // LineBreak，每行单独替换，偏移就只是行内偏移。
        var text = run.Text;
        if (text.IndexOf('\n') < 0 && text.IndexOf('\r') < 0)
        {
            SubstituteLine(run);
            return;
        }
        if (run.SiblingInlines is not { } siblings)
        {
            // 还没挂进树：没有兄弟集合可拆，只能保持旧行为（调用方都先 Add 再调这里）
            SubstituteLine(run);
            return;
        }

        // 替换与拼装必须分成两趟，不能"插一行、替一行"。库的匹配会从这段文本的末尾向后多读
        // 最多 50 个字符，跨出边界就落进紧邻的原始 run；它的删除/插入会把那个 Run 的节点整个
        // 换掉，`run` 随即脱树（Parent 变 null），下一轮拿它做 InsertBefore 就是
        // InlineCollection.ValidateChild 里那条 NRE（2026-12-07 实测，1202 条真实正文里 74 条
        // 能复发；触发样板：「👕 … 🚿 不宜\n和风天气 …」）。
        // 所以每行克隆先放进一个只有它自己的临时块里替换（上下文没有邻居，读不过去），
        // 产出的整串内联再摘下来；最后一次性拼到原始 run 前面，这一趟里不再调用库。
        var lines = text.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
        // 宿主要带上原始 run 的排版上下文（这一层取的是生效值，run 此刻还挂在树上）：
        // EmojiInline 的图形尺寸在构造那一刻按所在位置的字号烘死，宿主落回默认 12 号
        // 会把字形画小——实测天气卡片最宽行从 154.98 缩到 151.86。
        var host = Typography(run);
        var pieces = new List<Inline>(lines.Length * 2);
        for (var i = 0; i < lines.Length; i++)
        {
            if (i > 0) pieces.Add(new LineBreak());
            var line = CloneWithText(run, lines[i]);
            if (MatchesEmoji(lines[i])) SubstituteIsolated(line, pieces, host);
            else pieces.Add(line);
        }
        foreach (var piece in pieces) siblings.InsertBefore(run, piece);
        siblings.Remove(run);
    }

    /// <summary>克隆时只搬本地值（见 <see cref="CloneWithText"/>），所以临时宿主得显式拿生效值。</summary>
    private static (FontFamily Family, double Size, Brush Foreground) Typography(Run run) =>
        (run.FontFamily, run.FontSize, run.Foreground);

    /// <summary>
    /// 在一个只剩自己的宿主块里替换，然后把宿主里这一串（Run 与 EmojiInline 交错的兄弟）原样
    /// 搬进 <paramref name="sink"/>。搬之前必须先从宿主摘下来：一个 Inline 只能挂在一个集合上，
    /// 带着宿主去插目标会抛"已有父集合"。
    /// </summary>
    private static void SubstituteIsolated(Run line, List<Inline> sink,
        (FontFamily Family, double Size, Brush Foreground) typography)
    {
        var host = new TextBlock
        {
            FontFamily = typography.Family,
            FontSize = typography.Size,
            Foreground = typography.Foreground
        };
        host.Inlines.Add(line);
        SubstituteLine(line);
        foreach (var child in host.Inlines.ToList())
        {
            host.Inlines.Remove(child);
            sink.Add(child);
        }
    }

    private static void SubstituteLine(Run run)
    {
        try
        {
            Emoji.Wpf.FlowDocumentExtensions.SubstituteGlyphs(run);
        }
        catch (Exception e)
        {
            AppLog.EmojiSubstituteFailed(e.GetType().Name);
        }
    }

    /// <summary>
    /// 拆行时只搬<b>本地设置过</b>的样式：直接读 <c>source.FontFamily</c> 拿到的是解析后的生效值
    /// （原本继承自段落的 Segoe UI 会被固化成 Microsoft YaHei UI），行宽因此比原树宽出几个像素，
    /// 标尺与文档就对不上了。粗体/链接色/行内码这些本来就在 Run 上设了本地值，照样带过去。
    /// </summary>
    private static Run CloneWithText(Run source, string text)
    {
        var run = new Run(text);
        CopyLocal(source, run, TextElement.FontWeightProperty);
        CopyLocal(source, run, TextElement.FontStyleProperty);
        CopyLocal(source, run, TextElement.FontFamilyProperty);
        CopyLocal(source, run, TextElement.FontSizeProperty);
        CopyLocal(source, run, TextElement.ForegroundProperty);
        CopyLocal(source, run, TextElement.BackgroundProperty);
        CopyLocal(source, run, Inline.TextDecorationsProperty);
        return run;
    }

    private static void CopyLocal(Run source, Run target, DependencyProperty property)
    {
        var value = source.ReadLocalValue(property);
        if (!ReferenceEquals(value, DependencyProperty.UnsetValue)) target.SetValue(property, value);
    }

    /// <summary>
    /// 这一串里有没有 emoji。判据不自己维护码位表——直接问 <c>Emoji.Wpf</c> 编译好的那支正则，
    /// 它认的就是它待会儿要替换的那些序列（代理项、ZWJ、变体选择符、旗帜、keycap 都在内）。
    /// 正则还没水合（<see cref="Prewarm"/> 之前）时答"有"，让这一条走回原来的路，不出漏替换。
    /// </summary>
    public static bool MatchesEmoji(string? text) => text switch
    {
        null or { Length: 0 } => false,
        _ => Emoji.Wpf.EmojiData.MatchOne is not { } match || match.IsMatch(text)
    };

    /// <summary>
    /// 首次替换要付一次性的字形表初始化（实测约 500 ms，落在哪个线程哪个线程就卡）。
    /// 这里在后台 STA 线程上先把它付掉：整轮 1.1–1.6 s 全在 UI 线程之外，
    /// 之后 UI 线程首次替换降到 7–12 ms。幂等，重复调用直接返回。
    /// </summary>
    public static void Prewarm()
    {
        if (Interlocked.Exchange(ref _prewarmed, 1) == 1) return;
        var thread = new Thread(() =>
        {
            try
            {
                Emoji.Wpf.EmojiData.Load();
                // 光 Load() 还不够：真正贵的是第一次排版字形，所以在这儿做一次丢掉就好的替换
                var probe = new TextBlock();
                var run = new Run("\U0001F600");
                probe.Inlines.Add(run);
                // 预筛用的那支正则也是第一次才建，留到 UI 线程上就是第一条消息付这笔钱
                Emoji.Wpf.EmojiData.MatchOne?.IsMatch("\U0001F600");
                Emoji.Wpf.FlowDocumentExtensions.SubstituteGlyphs(run);
            }
            catch (Exception e)
            {
                AppLog.EmojiPrewarmFailed(e.GetType().Name);
            }
        });
        // FrameworkElement 只能在 STA 线程上构造，否则 InvalidOperationException
        thread.SetApartmentState(ApartmentState.STA);
        thread.IsBackground = true;
        thread.Start();
    }
}

/// <summary>
/// 会话列表摘要那种"文本来自 Binding"的地方用的薄控件：
/// <see cref="Source"/> 是真依赖属性，变了就重建一个 Run 再替换。
/// 只有一层内联样式（整段用同一个 Style），所以不需要 Markdown 那套。
/// </summary>
public sealed class EmojiTextBlock : TextBlock
{
    public static readonly DependencyProperty SourceProperty =
        DependencyProperty.Register(nameof(Source), typeof(string), typeof(EmojiTextBlock),
            new PropertyMetadata(null, (d, e) => ((EmojiTextBlock)d).Render(e.NewValue as string)));

    public string? Source
    {
        get => (string?)GetValue(SourceProperty);
        set => SetValue(SourceProperty, value);
    }

    private void Render(string? value)
    {
        Inlines.Clear();
        if (string.IsNullOrEmpty(value)) return;
        var run = new Run(value);
        Inlines.Add(run);
        EmojiText.Substitute(run);
    }
}
