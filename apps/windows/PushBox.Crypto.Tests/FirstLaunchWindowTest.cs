using System;
using System.Threading;
using System.Windows;
using System.Windows.Threading;
using PushBox.Windows.Views;
using Xunit;

namespace PushBox.Crypto.Tests;

/// <summary>
/// A XAML mistake (x:Name not matching a field, a panel that never folds) otherwise only surfaces when
/// someone clicks. This builds the object graph on an STA thread — no dispatcher pumping, no Show — so
/// the markup at least loads and the initial panel state is the one §7.5 describes.
/// </summary>
public class FirstLaunchWindowTest
{
    [Fact]
    public void FirstLaunchWindowBuildsFromXaml()
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                var window = new FirstLaunchWindow(new OnboardingModel());
                // 首屏只问一件事：创建还是恢复；网络参数与表单都不在眼前
                Assert.Equal(Visibility.Visible, window.ChoicePanelState);
                Assert.Equal(Visibility.Collapsed, window.EnrollPanelState);
                Assert.Equal(Visibility.Collapsed, window.RecoveryPanelState);
                Assert.Equal(Visibility.Collapsed, window.AdvancedPanelState);
                Assert.Equal(Visibility.Collapsed, window.BackupPanelState);
                Assert.False(string.IsNullOrWhiteSpace(window.SuggestedNameText));
                Assert.Null(window.ShownError);

                window.ShowRecoveryCodeInput();
                Assert.Equal(Visibility.Collapsed, window.ChoicePanelState);
                Assert.Equal(Visibility.Visible, window.EnrollPanelState);
                Assert.Equal(Visibility.Visible, window.RecoveryPanelState);
                Assert.Equal(Visibility.Collapsed, window.AdvancedPanelState);
            }
            catch (Exception e)
            {
                failure = e;
            }
            finally
            {
                Dispatcher.CurrentDispatcher.InvokeShutdown();
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.IsBackground = true;

        thread.Start();
        Assert.True(thread.Join(TimeSpan.FromSeconds(20)), "构造首启窗口没有按时完成");
        Assert.True(failure == null, failure?.ToString());
    }

    [Fact]
    public void AMissingServerAddressReopensTheAdvancedSectionInsteadOfSubmitting()
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                var window = new FirstLaunchWindow(new OnboardingModel());
                window.ShowRecoveryCodeInput();
                Assert.Equal(Visibility.Collapsed, window.AdvancedPanelState);

                // 地址为空时提交不发请求，只把「高级」展开并把原因写在报错里
                window.Submit(join: true);
                Assert.Equal(Visibility.Visible, window.AdvancedPanelState);
                Assert.Contains("服务器地址", window.ShownError ?? "");
            }
            catch (Exception e)
            {
                failure = e;
            }
            finally
            {
                Dispatcher.CurrentDispatcher.InvokeShutdown();
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.IsBackground = true;

        thread.Start();
        Assert.True(thread.Join(TimeSpan.FromSeconds(20)), "提交空服务器地址的校验没有按时完成");
        Assert.True(failure == null, failure?.ToString());
    }
}
