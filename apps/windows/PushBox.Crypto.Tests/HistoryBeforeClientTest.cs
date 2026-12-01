using System.Linq;
using System.Net;
using System.Net.Http;
using System.Threading.Tasks;
using PushBox.Windows.Crypto;
using PushBox.Windows.Data;
using PushBox.Windows.Net;
using Xunit;

namespace PushBox.Crypto.Tests;

/// <summary>
/// §5.2 向上补历史那条客户端通道：查询串固定顺序、签的就是上场那串、密封盒里那页按时间正序绑回来。
/// 这条路不推进任何游标——它回答"这一屏再往上还有什么"，与 after_seq 那条各管一件事。
/// </summary>
public class HistoryBeforeClientTest
{
    private const string BaseUrl = "http://127.0.0.1:8081";
    private const string Channel = "83271504";

    private static readonly byte[] DeviceEncPriv =
        Support.Hex(Support.Str(Support.Vectors.GetProperty("inputs"), "device_enc_priv"));

    private static readonly byte[] DeviceSignSeed =
        Support.Hex(Support.Str(Support.Vectors.GetProperty("inputs"), "device_sign_seed"));

    [Fact]
    public async Task TheQueryThatGetsSignedIsTheOneThatLeaves()
    {
        var handler = Page();
        var identity = Device();

        await Client(handler).BeforeAsync(identity, 1200L, Channel, "jen kins", 25);

        var request = handler.Single();
        Assert.Equal("GET", request.Method);
        Assert.Equal("/api/v1/messages/before", request.Path);
        // 参数顺序固定为 before_seq, channel_no, sender_id, limit；空格是 %20 不是 +
        Assert.Equal("?before_seq=1200&channel_no=" + Channel + "&sender_id=jen%20kins&limit=25",
            request.Query);
        AssertSigned(request, identity);
    }

    [Theory]
    [InlineData(100L, null, null, 50, "before_seq=100&limit=50")]
    [InlineData(100L, "", "   ", 50, "before_seq=100&limit=50")]
    [InlineData(7L, "83271504", "jenkins", 100, "before_seq=7&channel_no=83271504&sender_id=jenkins&limit=100")]
    [InlineData(7L, "8 3", "磁盘 agent", 100,
        "before_seq=7&channel_no=8%203&sender_id=%E7%A3%81%E7%9B%98%20agent&limit=100")]
    public void BlankFiltersAreOmittedAndValuesAreEscaped(long beforeSeq, string? channelNo,
        string? senderId, int limit, string expected) =>
        Assert.Equal(expected, DeviceClient.BeforeQuery(beforeSeq, channelNo, senderId, limit));

    [Fact]
    public async Task BlankFiltersDoNotNarrowTheConversationOnTheWire()
    {
        // 空串要是拼成 channel_no= 发上去，服务端会把它当"收窄到空串"，一页直接是空的
        var handler = Page();

        await Client(handler).BeforeAsync(Device(), 9L, "  ", "");

        Assert.Equal("?before_seq=9&limit=100", handler.Single().Query);
    }

    [Fact]
    public async Task ThePageComesOutOfTheSealedBoxInChronologicalOrder()
    {
        var handler = Page(Body());
        var identity = Device();

        var page = await Client(handler).BeforeAsync(identity, 1201L, Channel, "jenkins");

        // 没有 tombstone：这条路只回"能画出来的旧消息"，删掉的不该被贴回屏上
        Assert.Empty(page.Tombstones);
        Assert.True(page.HasMore);
        Assert.Equal(500L, page.LatestSeq);
        Assert.Equal(3, page.Messages.Count);
        Assert.Equal(new[] { 1198L, 1199L, 1200L },
            page.Messages.Select(m => m.Seq).ToArray());
        Assert.Equal("01J8M4ZCQ1", page.Messages[0].Id);
        Assert.Equal(Channel, page.Messages[0].ChannelNo);
        Assert.Equal("jenkins", page.Messages[0].SenderId);
        Assert.Equal("历史一条", page.Messages[0].Content);
        AssertSigned(handler.Single(), identity);
    }

    // ---- fixtures ------------------------------------------------------------------------------

    private static DeviceIdentity Device() => new(
        "dev_7f3a", DeviceEncPriv, DeviceSignSeed, "pbk_1a2b3c4d5e6f", "grp_001", BaseUrl, null, 0L);

    private static DeviceClient Client(FakeHandler handler) => new(new HttpClient(handler));

    private static FakeHandler Page(string body =
        "{\"messages\":[],\"tombstones\":[],\"latest_seq\":500,\"has_more\":false}") =>
        new(_ => Support.Reply(HttpStatusCode.OK, Support.SealRestResponse(body)));

    /// <summary>服务端那条 SQL 已经是"倒序取、正序回"，这里照它给的顺序写一份。</summary>
    private static string Body() =>
        """
        {"messages":[
        {"seq":1198,"id":"01J8M4ZCQ1","channel_no":"83271504","sender_id":"jenkins",
         "sender_name":"Jenkins CI","sender_avatar":"/api/v1/avatars/0123","type":"text",
         "summary":"历史一条","content":"历史一条","level":"info","media":[],
         "media_status":"none","created_at":1765499700000},
        {"seq":1199,"id":"01J8M4ZCQ2","channel_no":"83271504","sender_id":"jenkins",
         "sender_name":"Jenkins CI","type":"text","summary":"历史二条","content":"历史二条",
         "level":"info","media":[],"media_status":"none","created_at":1765499800000},
        {"seq":1200,"id":"01J8M4ZCQ3","channel_no":"83271504","sender_id":"jenkins",
         "sender_name":"Jenkins CI","type":"text","summary":"历史三条","content":"历史三条",
         "level":"info","media":[],"media_status":"none","created_at":1765499900000}],
        "tombstones":[],"latest_seq":500,"has_more":true}
        """;

    private static void AssertSigned(RecordedRequest request, DeviceIdentity identity) =>
        Assert.True(Verifies(request, identity, request.Query.Length > 1 ? request.Query[1..] : null));

    private static bool Verifies(RecordedRequest request, DeviceIdentity identity, string? query)
    {
        var canonical = RestCanonical.Build(identity.DeviceId, request.Method, request.Path, query,
            request.Body, long.Parse(request.Header("X-PB-Ts")), B64Url.Decode(request.Header("X-PB-Nonce")));
        return Ed25519Sign.Verify(Ed25519Sign.DerivePublic(identity.SignPrivSeed), canonical,
            B64Url.Decode(request.Header("X-PB-Sig")));
    }
}
