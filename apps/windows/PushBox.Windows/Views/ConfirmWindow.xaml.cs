using System.Windows;
using System.Windows.Controls;
using PushBox.Windows.Themes;

namespace PushBox.Windows.Views;

/// <summary>
/// §9.3 的二次确认。原来是 <c>MessageBox</c>：深色档下弹层惨白、按钮系统蓝，和两套色板都对不上。
/// 这一扇只做"问一句、回一个是/否"，正文与按钮文字由调用方给；默认按钮与 Esc 的落点按危险程度安排：
/// 破坏性操作用 <c>Button.Danger</c> 且默认焦点在"取消"，回车误触不会把东西删掉。
/// </summary>
public sealed partial class ConfirmWindow : Window
{
    public ConfirmWindow(string question, string detail, string confirmText, bool destructive)
    {
        InitializeComponent();
        TitleBarTheme.Follow(this);
        QuestionText.Text = question;
        DetailText.Text = detail;
        ConfirmButton.Content = confirmText;
        ConfirmButton.SetResourceReference(StyleProperty, destructive ? "Button.Danger" : "Button.Primary");
        if (destructive) CancelButton.IsDefault = true;
        else ConfirmButton.IsDefault = true;
        Loaded += (_, _) => (destructive ? (Control)CancelButton : ConfirmButton).Focus();
    }

    /// <summary>开一扇模态确认并等结果。没有主窗（首启/退出中）时退回屏幕居中，不炸在 Owner 上。</summary>
    public static bool Ask(Window? owner, string question, string detail,
        bool destructive = true, string confirmText = "确定")
    {
        var window = new ConfirmWindow(question, detail, confirmText, destructive);
        if (owner is { IsVisible: true }) window.Owner = owner;
        else window.WindowStartupLocation = WindowStartupLocation.CenterScreen;
        return window.ShowDialog() == true;
    }

    private void OnConfirm(object sender, RoutedEventArgs e) => DialogResult = true;
}
