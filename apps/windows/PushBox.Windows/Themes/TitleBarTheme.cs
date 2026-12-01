using System;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;

namespace PushBox.Windows.Themes;

/// <summary>
/// 标题栏的深浅色。WPF 自己的标题栏不读应用里的 token 字典，所以换主题时内容区变暗、
/// 标题栏仍是系统那条白带——两个窗口并排时最割裂的就是这一截。
/// 这里只做一件事：把 <c>DWMWA_USE_IMMERSIVE_DARK_MODE</c> 按当前档位打给 DWM，
/// 并在 <see cref="ThemeManager.Changed"/> 之后再打一次（系统设置里换深色、设置页手动换都走这个事件）。
/// </summary>
public static class TitleBarTheme
{
    /// <summary>Win10 20H1（19041）起的属性号；更早的 1809 用的是 19，目标框架是 19041，19 只作兜底。</summary>
    private const int UseImmersiveDarkMode = 20;

    private const int UseImmersiveDarkModeOld = 19;

    /// <summary>
    /// 窗口在构造里调一次就够了。<c>SourceInitialized</c> 之前句柄还不存在，那时换主题的事件会落空，
    /// 但那一拍之后窗口自己的 SourceInitialized 会按"当前档位"补打一次，不会漏。
    /// </summary>
    public static void Follow(Window window)
    {
        var handle = IntPtr.Zero;

        void Apply()
        {
            var hwnd = handle != IntPtr.Zero ? handle : new WindowInteropHelper(window).Handle;
            if (hwnd == IntPtr.Zero) return;
            var dark = ThemeManager.IsDarkTheme ? 1 : 0;
            // 老系统会回非 0，换 19 再试一次；两次都失败就随它——标题栏不跟色不影响任何功能
            if (DwmSetWindowAttribute(hwnd, UseImmersiveDarkMode, ref dark, sizeof(int)) != 0)
                DwmSetWindowAttribute(hwnd, UseImmersiveDarkModeOld, ref dark, sizeof(int));
        }

        window.SourceInitialized += (_, _) =>
        {
            handle = new WindowInteropHelper(window).Handle;
            Apply();
        };

        void OnThemeChanged()
        {
            // SystemEvents 的回调不在 UI 线程；句柄与 DWM 调用都只能在窗口线程上做
            if (!window.Dispatcher.HasShutdownStarted) window.Dispatcher.BeginInvoke(Apply);
        }

        ThemeManager.Changed += OnThemeChanged;
        window.Closed += (_, _) => ThemeManager.Changed -= OnThemeChanged;
    }

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attribute, ref int value, int size);
}
