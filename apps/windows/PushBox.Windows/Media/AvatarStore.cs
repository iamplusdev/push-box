using System;
using System.IO;
using System.Linq;
using PushBox.Windows.Logging;

namespace PushBox.Windows.Media;

/// <summary>磁盘上那一份头像：字节 + 它是什么时候从服务端真拿到的。</summary>
public readonly record struct AvatarRecord(byte[] Bytes, DateTimeOffset Landed);

/// <summary>
/// §4.5 头像的落盘层。头像 token 恒为 <c>sha256(sender_id)</c>，服务端按 (频道, 发送者) 覆盖写，
/// 所以"这张脸换没换"在本机只剩一个信号：手里这份字节放了多久。因此每个 token 存两个文件——
/// <c>{token}.img</c> 是字节、<c>{token}.time</c> 是取回来的时刻（UTC ticks），
/// 进程重启后 TTL 复核还能接着从"上次真正拿到"算起，而不是从"这次读到"算起。
///
/// 放在 <c>media_cache/avatars/</c> 下：退出空间按 <c>media_cache</c> 整目录删，头像跟着走；
/// 而 <c>%LOCALAPPDATA%\PushBox\avatars</c> 是"本机设头像"那份手工文件，两回事。
/// </summary>
public sealed class AvatarStore
{
    /// <summary>一个人一张脸，封顶的头像文件数。压掉最旧的，语义与 <c>toast-avatar</c> 那份一致。</summary>
    public const int FileCap = 256;

    private const string BytesSuffix = ".img";
    private const string StampSuffix = ".time";

    private readonly object _gate = new();

    public AvatarStore(string? directory = null) => DirectoryPath = directory ?? DefaultDirectory;

    public static string DefaultDirectory =>
        Path.Combine(MediaCache.DefaultDirectory, "avatars");

    public string DirectoryPath { get; }

    /// <summary>命中返回字节与"真正拿到"的时刻；文件不在、或读一半被清了都当没命中。 */
    public AvatarRecord? Get(string token)
    {
        var stem = StemOf(token);
        lock (_gate)
        {
            var path = Path.Combine(DirectoryPath, stem + BytesSuffix);
            try
            {
                if (!File.Exists(path)) return null;
                var bytes = File.ReadAllBytes(path);
                if (bytes.Length == 0) return null;
                return new AvatarRecord(bytes, ReadStamp(stem));
            }
            catch (IOException)
            {
                return null;
            }
            catch (UnauthorizedAccessException)
            {
                return null;
            }
        }
    }

    /// <summary>盖上这一张与新时刻（覆盖写）。磁盘写不进去不该让头像看不见——
    /// 内存那一层还在，进程内照常显示，这里只留一行痕迹。</summary>
    public void Put(string token, byte[] bytes, DateTimeOffset landed)
    {
        if (bytes.Length == 0) return;
        var stem = StemOf(token);
        lock (_gate)
        {
            try
            {
                Directory.CreateDirectory(DirectoryPath);
                var path = Path.Combine(DirectoryPath, stem + BytesSuffix);
                var temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
                try
                {
                    File.WriteAllBytes(temp, bytes);
                    File.Move(temp, path, true);
                }
                catch
                {
                    TryDelete(temp);
                    throw;
                }

                File.WriteAllText(Path.Combine(DirectoryPath, stem + StampSuffix),
                    landed.UtcTicks.ToString(System.Globalization.CultureInfo.InvariantCulture));
                Prune();
            }
            catch (IOException e)
            {
                AppLog.MediaCacheWriteFailed(e.GetType().Name);
            }
            catch (UnauthorizedAccessException e)
            {
                AppLog.MediaCacheWriteFailed(e.GetType().Name);
            }
        }
    }

    /// <summary>单键作废：服务端明说这张脸换了/没了，磁盘上那份也不再可信。</summary>
    public void Evict(string token)
    {
        var stem = StemOf(token);
        lock (_gate)
        {
            TryDelete(Path.Combine(DirectoryPath, stem + BytesSuffix));
            TryDelete(Path.Combine(DirectoryPath, stem + StampSuffix));
        }
    }

    /// <summary>退出空间/清理缓存：整个目录带走。</summary>
    public void Clear()
    {
        lock (_gate)
        {
            if (!Directory.Exists(DirectoryPath)) return;
            foreach (var path in Directory.EnumerateFiles(DirectoryPath)) TryDelete(path);
        }
    }

    private DateTimeOffset ReadStamp(string stem)
    {
        try
        {
            var text = File.ReadAllText(Path.Combine(DirectoryPath, stem + StampSuffix)).Trim();
            return long.TryParse(text, System.Globalization.NumberStyles.Integer,
                System.Globalization.CultureInfo.InvariantCulture, out var ticks) && ticks > 0
                ? new DateTimeOffset(ticks, TimeSpan.Zero)
                // 有字节没时刻（写到一半被杀）：当"很久以前拿到的"处理——先画出去，再复核一次
                : DateTimeOffset.MinValue;
        }
        catch (IOException)
        {
            return DateTimeOffset.MinValue;
        }
        catch (UnauthorizedAccessException)
        {
            return DateTimeOffset.MinValue;
        }
    }

    /// <summary>调用方必须持有 _gate。按写入时间从旧到新删，压到 <see cref="FileCap"/> 以内。</summary>
    private void Prune()
    {
        var files = Directory.EnumerateFiles(DirectoryPath, "*" + BytesSuffix)
            .Select(path => (Path: path, Time: SafeWriteTime(path)))
            .OrderByDescending(item => item.Time)
            .Skip(FileCap)
            .ToList();
        foreach (var (path, _) in files)
        {
            var stem = Path.GetFileNameWithoutExtension(path);
            TryDelete(path);
            TryDelete(Path.Combine(DirectoryPath, stem + StampSuffix));
        }
    }

    private static DateTime SafeWriteTime(string path)
    {
        try
        {
            return File.GetLastWriteTimeUtc(path);
        }
        catch (IOException)
        {
            return DateTime.MinValue;
        }
    }

    /// <summary>token 本来就是十六进制，这里只做文件名消毒：万一哪天换了编码带 <c>/</c>，
    /// 直接拼会写出目录外或读不回的文件。</summary>
    private static string StemOf(string token)
    {
        var chars = new char[Math.Min(token.Length, 64)];
        for (var i = 0; i < chars.Length; i++)
        {
            var c = token[i];
            chars[i] = char.IsAsciiLetterOrDigit(c) || c == '-' || c == '_' ? c : '_';
        }

        return new string(chars);
    }

    private static void TryDelete(string path)
    {
        try
        {
            File.Delete(path);
        }
        catch (IOException)
        {
        }
        catch (UnauthorizedAccessException)
        {
        }
    }
}
