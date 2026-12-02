using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace PushBox.Windows.Media;

/// <summary>
/// 取到的字节变 <see cref="BitmapImage"/>。<c>CacheOption.OnLoad</c> + <see cref="Freeze"/> 是硬要求：
/// 默认的 OnDemand 会让解码器一直攥着那个 MemoryStream，槽位换图时前一张永远不释放；
/// 不 Freeze 则每个位图都只能待在它自己那条线程上，列表复用时会炸跨线程访问。
///
/// 列表里的图都按<b>展示宽</b>采样：一张 4000 宽的原图解成满尺寸，既占内存又要缩一遍才上屏，
/// 而头像、九宫格、看图窗显示的像素数都由控件宽度定死了。<see cref="FromBytes"/> 不给宽度时
/// 仍解满尺寸——复制图片那条路要的就是原图。
/// </summary>
public static class ImageSourceOf
{
    public static BitmapImage? FromBytes(byte[]? bytes, int? decodeWidth = null)
    {
        if (bytes is not { Length: > 0 }) return null;
        try
        {
            using var stream = new MemoryStream(bytes);
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.StreamSource = stream;
            if (decodeWidth is > 0) image.DecodePixelWidth = decodeWidth.Value;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (System.Exception e) when (e is IOException or System.InvalidOperationException
                                         or System.NotSupportedException)
        {
            // 桶里躺着一张解码不了的字节（服务端 MIME 白名单之外的历史对象）时，
            // 这个槽位回到占位而不是把整个会话列表带崩
            return null;
        }
    }

    /// <summary>解码挪到线程池；回来的是 Freeze 过的位图，可以直接交给任何线程的控件。</summary>
    public static Task<BitmapImage?> FromBytesAsync(byte[]? bytes, int? decodeWidth = null) =>
        Task.Run(() => FromBytes(bytes, decodeWidth));

    /// <summary>本机头像文件的解码：坏文件回 null，落回首字占位而不是把列表带崩。</summary>
    public static BitmapImage? FromFile(string? path, int? decodeWidth = null)
    {
        if (string.IsNullOrWhiteSpace(path)) return null;
        try
        {
            var full = Path.GetFullPath(path!);
            if (!File.Exists(full)) return null;
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.UriSource = new Uri(full);
            if (decodeWidth is > 0) image.DecodePixelWidth = decodeWidth.Value;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (System.Exception)
        {
            return null;
        }
    }

    /// <summary>一个控件要占 <paramref name="dipWidth"/> 个设备无关单位时，按当前 DPI 该解多少像素宽。</summary>
    public static int DecodeWidthOf(Visual visual, double dipWidth)
    {
        double scale;
        try
        {
            scale = VisualTreeHelper.GetDpi(visual).DpiScaleX;
        }
        catch (System.Exception)
        {
            // 还没接进可视树（用例、建树中途）：按 96 DPI 算，解码只会更小不会更大
            scale = 1;
        }
        if (!(scale > 0)) scale = 1;
        return Math.Max(1, (int)Math.Ceiling(dipWidth * scale));
    }
}
