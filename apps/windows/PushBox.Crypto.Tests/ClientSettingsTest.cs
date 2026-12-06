using System;
using System.IO;
using PushBox.Windows.Settings;
using PushBox.Windows.Themes;
using PushBox.Windows.Update;
using Xunit;

namespace PushBox.Crypto.Tests;

/// <summary>
/// W13 的偏好落盘：<c>%LOCALAPPDATA%\PushBox\settings.json</c>。这一份全是可公开的行为开关，
/// 所以它的读法刻意和 <c>IdentityStore</c> 相反——身份文件坏了要报错（不能假装还有效），
/// 设置文件坏了就退回默认值（一次手改坏的文件不该让托盘起不来）。
/// </summary>
public sealed class ClientSettingsTest : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(),
        "pushbox-settings-test-" + Guid.NewGuid().ToString("N"));

    public ClientSettingsTest() => Directory.CreateDirectory(_dir);

    [Fact]
    public void TheFileSitsNextToTheDatabaseAndTheIdentity()
    {
        var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        Assert.Equal(Path.Combine(local, "PushBox", "settings.json"), ClientSettings.FilePathIn());
        Assert.Equal(Path.Combine(local, "PushBox"), Path.GetDirectoryName(ClientSettings.FilePathIn()));
    }

    [Fact]
    public void AbsentFileReadsAsDefaults()
    {
        var settings = ClientSettings.Load(_dir);
        Assert.Equal(ClientSettings.Defaults, settings);
        Assert.True(settings.NotificationsEnabled);
        Assert.True(settings.CloseToTray);
        Assert.False(settings.QuietEnabled);
        // 开机自启默认**关**：从 bin\Debug 跑起来的开发实例不该在下次开机时自己爬起来
        Assert.False(settings.AutoStartEnabled);
        // 几何没记过就是 null，而不是 0：0 会被恢复逻辑当成"用户把窗口停在 (0,0)"
        Assert.Null(settings.WindowLeft);
        Assert.Null(settings.ListWidth);
        Assert.False(settings.WindowMaximized);
    }

    [Fact]
    public void EverythingRoundTripsThroughDisk()
    {
        var written = new ClientSettings
        {
            NotificationsEnabled = false,
            QuietEnabled = true,
            QuietStartMinute = 23 * 60 + 30,
            QuietEndMinute = 6 * 60 + 15,
            AutoStartEnabled = true,
            CloseToTray = false,
            AutoCheckUpdate = false,
            Theme = ThemeChoice.Dark,
            WindowLeft = 128.5,
            WindowTop = -40,
            WindowWidth = 1080,
            WindowHeight = 680,
            ListWidth = 320,
            WindowMaximized = true
        };
        written.Save(_dir);

        var loaded = ClientSettings.Load(_dir);
        // record 的相等按引用比镜像表，集合内容单独比
        Assert.Equal(written with { UpdateMirrors = Array.Empty<UpdateMirror>() },
            loaded with { UpdateMirrors = Array.Empty<UpdateMirror>() });
        Assert.Equal(written.UpdateMirrors, loaded.UpdateMirrors);
    }

    [Fact]
    public void SavingTwiceOverwritesInsteadOfMerging()
    {
        new ClientSettings { QuietEnabled = true }.Save(_dir);
        ClientSettings.Defaults.Save(_dir);

        // 整份覆盖写：关掉静默就必须真的关掉，留下一行 "quiet_enabled": true 是最难查的那种脏状态
        Assert.False(ClientSettings.Load(_dir).QuietEnabled);
    }

    [Theory]
    [InlineData("")]
    [InlineData("不是 JSON")]
    [InlineData("{\"notifications_enabled\":")]
    [InlineData("[]")]
    [InlineData("null")]
    [InlineData("\"notifications\"")]
    public void ACorruptFileFallsBackToDefaultsInsteadOfThrowing(string body)
    {
        File.WriteAllText(ClientSettings.FilePathIn(_dir), body);
        Assert.Equal(ClientSettings.Defaults, ClientSettings.Load(_dir));
    }

    [Fact]
    public void UnknownOrWronglyTypedFieldsAreSkippedOneByOne()
    {
        // 逐字段挑：一个字段读不动不该把别的字段一起带走，前向兼容（以后加的键）也走这条路
        File.WriteAllText(ClientSettings.FilePathIn(_dir),
            "{\"v\":1,\"notifications_enabled\":false,\"quiet_enabled\":\"yes\"," +
            "\"quiet_start_minute\":\"08:00\",\"future_switch\":true,\"auto_start\":true}");

        var settings = ClientSettings.Load(_dir);
        Assert.False(settings.NotificationsEnabled); // 合法的那一项照常生效
        Assert.True(settings.AutoStartEnabled);
        Assert.False(settings.QuietEnabled); // 这一项是字符串 "yes"：读不动就退回默认（默认关）
        Assert.Equal(ClientSettings.DefaultQuietStart, settings.QuietStartMinute);
    }

    [Theory]
    [InlineData("\"system\"", ThemeChoice.System)]
    [InlineData("\"light\"", ThemeChoice.Light)]
    [InlineData("\"dark\"", ThemeChoice.Dark)]
    [InlineData("\"DARK\"", ThemeChoice.Dark)]
    [InlineData("\" deep \"", ThemeChoice.System)]
    [InlineData("1", ThemeChoice.System)]
    [InlineData("null", ThemeChoice.System)]
    public void ThemeIsStoredAsAReadableWordAndAnythingElseMeansFollowSystem(string raw, ThemeChoice expected)
    {
        // 存 "light"/"dark" 而不是枚举序号：手改 settings.json 的人看得懂，加一档也不再改变旧文件的含义
        File.WriteAllText(ClientSettings.FilePathIn(_dir), "{\"theme\":" + raw + "}");

        Assert.Equal(expected, ClientSettings.Load(_dir).Theme);

        new ClientSettings { Theme = expected }.Save(_dir);
        Assert.Contains("\"theme\":\"" + (expected switch
        {
            ThemeChoice.Light => "light",
            ThemeChoice.Dark => "dark",
            _ => "system"
        }) + "\"", File.ReadAllText(ClientSettings.FilePathIn(_dir)));
    }

    /// <summary>
    /// 几何那一项读不动时退回 null（"没记过"），而不是 0：0 会被恢复逻辑当成"用户把窗口停在屏幕左上角"，
    /// 而且 0 宽 0 高会被顶到最小尺寸——一处手改坏的文件不该把窗口形状也改掉。
    /// </summary>
    [Fact]
    public void GeometryThatIsNotANumberReadsAsNeverSaved()
    {
        File.WriteAllText(ClientSettings.FilePathIn(_dir),
            "{\"window_left\":\"left\",\"window_top\":null,\"window_width\":1080," +
            "\"window_height\":680,\"list_width\":320}");

        var settings = ClientSettings.Load(_dir);
        Assert.Null(settings.WindowLeft);
        Assert.Null(settings.WindowTop);
        // 同一次读取里合法的那几项照常生效：一条坏字段不该把整份几何带走
        Assert.Equal(1080d, settings.WindowWidth!.Value);
        Assert.Equal(320d, settings.ListWidth!.Value);
    }

    [Theory]
    [InlineData(1440, 1439)]
    [InlineData(-1, 0)]
    [InlineData(100000, 1439)]
    [InlineData(0, 0)]
    [InlineData(1350, 1350)]
    public void MinuteValuesAreClampedRatherThanRejected(int raw, int expected)
    {
        Assert.Equal(expected, ClientSettings.ClampMinute(raw));

        File.WriteAllText(ClientSettings.FilePathIn(_dir),
            "{\"quiet_start_minute\":" + raw + ",\"quiet_end_minute\":" + raw + "}");
        var settings = ClientSettings.Load(_dir);
        Assert.Equal(expected, settings.QuietStartMinute);
        Assert.Equal(expected, settings.QuietEndMinute);
    }

    [Fact]
    public void WithQuietWindowSetsAllThreeAtOnce()
    {
        // 起止与开关一起改：只翻开关而留下上一次拖出来的窗口，是这类设置页最容易写错的地方
        var settings = ClientSettings.Defaults.WithQuietWindow(true, 25 * 60, -10);

        Assert.True(settings.QuietEnabled);
        Assert.Equal(ClientSettings.MinutesPerDay - 1, settings.QuietStartMinute);
        Assert.Equal(0, settings.QuietEndMinute);
        // 关掉静默时窗口值原样留着，再打开就是上次那一段
        Assert.Equal(ClientSettings.MinutesPerDay - 1, settings.WithQuietWindow(false, 1439, 0).QuietStartMinute);
    }

    /// <summary>
    /// 更新下载的代理那一档是"这台机器怎么上网"，下次升级还要用，所以必须落盘；
    /// 存成 <c>"system"/"direct"/"custom"</c>，手改坏了也只是回到"跟随系统"，不作废整份设置。
    /// </summary>
    [Fact]
    public void TheUpdateProxySurvivesARoundTrip()
    {
        var saved = new ClientSettings
        {
            UpdateProxy = UpdateProxyMode.Custom,
            UpdateProxyAddress = "127.0.0.1:7890"
        };
        saved.Save(_dir);

        var loaded = ClientSettings.Load(_dir);
        Assert.Equal(UpdateProxyMode.Custom, loaded.UpdateProxy);
        Assert.Equal("127.0.0.1:7890", loaded.UpdateProxyAddress);

        File.WriteAllText(ClientSettings.FilePathIn(_dir), "{\"update_proxy\":\"socks\"}");
        Assert.Equal(UpdateProxyMode.System, ClientSettings.Load(_dir).UpdateProxy);
    }

    /// <summary>镜像表同样是机器的属性：这台机器直连不通 GitHub，下次升级还得走同一张表。</summary>
    [Fact]
    public void TheUpdateMirrorsSurviveARoundTrip()
    {
        new ClientSettings
        {
            UpdateDirect = false,
            UpdateMirrors = new[]
            {
                new UpdateMirror("mine", "我的镜像", "https://mirror.example/{url}", true, true, "公司内网"),
                new UpdateMirror("other", "另一个", "https://other.example/{path}", false, false)
            }
        }.Save(_dir);

        var loaded = ClientSettings.Load(_dir);
        Assert.False(loaded.UpdateDirect);
        Assert.Equal(2, loaded.UpdateMirrors.Count);
        Assert.Equal(new UpdateMirror("mine", "我的镜像", "https://mirror.example/{url}", true, true, "公司内网"),
            loaded.UpdateMirrors[0]);
        Assert.Equal("other", loaded.UpdateMirrors[1].Id);

        // 没存过就用内置六条，直连默认开
        Assert.True(ClientSettings.Defaults.UpdateDirect);
        Assert.Equal(UpdateMirrors.Defaults, ClientSettings.Defaults.UpdateMirrors);
    }

    /// <summary>老文件只有三档 update_source：按当时的语义翻过来，读出去之后再保存就是新格式。</summary>
    [Fact]
    public void TheLegacySourceChoiceMigratesToTheMirrorList()
    {
        File.WriteAllText(ClientSettings.FilePathIn(_dir), "{\"update_source\":\"direct\"}");
        var direct = ClientSettings.Load(_dir);
        Assert.True(direct.UpdateDirect);
        Assert.All(direct.UpdateMirrors, m => Assert.False(m.Enabled));

        File.WriteAllText(ClientSettings.FilePathIn(_dir),
            "{\"update_source\":\"custom\",\"update_source_prefix\":\"gh-proxy.com\"}");
        var custom = ClientSettings.Load(_dir);
        Assert.False(custom.UpdateDirect);
        var only = Assert.Single(custom.UpdateMirrors);
        Assert.True(only.Enabled);
        Assert.Equal("https://gh-proxy.com/{url}", only.Template);

        File.WriteAllText(ClientSettings.FilePathIn(_dir), "{\"update_source\":\"ftp\"}");
        var auto = ClientSettings.Load(_dir);
        Assert.True(auto.UpdateDirect);
        Assert.Equal(UpdateMirrors.Defaults, auto.UpdateMirrors);
    }

    /// <summary>手改坏一行只丢这一行，别让整份设置退回默认；{path} 模板也不许冒充能查 API。</summary>
    [Fact]
    public void ABrokenMirrorRowIsDroppedWithoutLosingTheRest()
    {
        File.WriteAllText(ClientSettings.FilePathIn(_dir), """
            {"update_mirrors":[
              {"id":"good","name":"好的","template":"https://good.example/{url}","enabled":true},
              {"id":"api-path","name":"路径","template":"https://path.example/{path}","for_api":true,"enabled":true},
              "not an object"
            ]}
            """);

        var loaded = ClientSettings.Load(_dir);
        Assert.Equal(2, loaded.UpdateMirrors.Count);
        Assert.False(loaded.UpdateMirrors[1].ForApi);
    }

    [Fact]
    public void SavingCreatesTheDirectoryWhenItIsNotThereYet()
    {
        var nested = Path.Combine(_dir, "first", "run");
        Assert.False(Directory.Exists(nested));

        ClientSettings.Defaults.Save(nested);
        Assert.True(File.Exists(ClientSettings.FilePathIn(nested)));
    }

    public void Dispose()
    {
        try
        {
            if (Directory.Exists(_dir)) Directory.Delete(_dir, true);
        }
        catch (IOException)
        {
            // 临时目录删不掉不影响结论
        }
    }
}
