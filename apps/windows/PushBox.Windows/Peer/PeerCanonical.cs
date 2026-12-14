using System.Text;
using PushBox.Windows.Crypto;

namespace PushBox.Windows.Peer;

/// <summary>
/// 直连握手的签名 canonical；必须与 Android 的 PeerCanonical 逐字节一致。
/// 换行分隔、不转义文件名（UTF-8 原样），最后一行没有尾随换行。
/// </summary>
public static class PeerCanonical
{
    public static byte[] Hello(string from, string to, string msgId, long ts, byte[] nonce,
        byte[] ephPub, string fileName, long fileSize, string sha256, long offset) =>
        Encoding.UTF8.GetBytes(
            $"pushbox-peer-hello-v1\n{from}\n{to}\n{msgId}\n{ts}\n{B64Url.Encode(nonce)}\n"
            + $"{B64Url.Encode(ephPub)}\n{fileName}\n{fileSize}\n{sha256}\n{offset}");

    public static byte[] Accept(string from, string to, string msgId, long ts, byte[] nonce,
        byte[] ephPub, long offset, string sha256, bool complete) =>
        Encoding.UTF8.GetBytes(
            $"pushbox-peer-accept-v1\n{from}\n{to}\n{msgId}\n{ts}\n{B64Url.Encode(nonce)}\n"
            + $"{B64Url.Encode(ephPub)}\n{offset}\n{sha256}\n{(complete ? "true" : "false")}");
}
