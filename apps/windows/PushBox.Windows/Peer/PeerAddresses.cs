using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace PushBox.Windows.Peer;

/// <summary>服务端只接受字面地址；这里把本机可被同 Space 设备访问的地址挑出来。</summary>
public static class PeerAddresses
{
    public static bool IsPrivateHost(string host)
    {
        if (host.Contains(':'))
        {
            var lower = host.ToLowerInvariant();
            return lower.StartsWith("fc") || lower.StartsWith("fd") || lower.StartsWith("fe8")
                || lower.StartsWith("fe9") || lower.StartsWith("fea") || lower.StartsWith("feb");
        }

        var parts = host.Split('.');
        if (parts.Length != 4 || !int.TryParse(parts[0], out var a) || !int.TryParse(parts[1], out var b))
            return false;
        return a == 10 || (a == 172 && b is >= 16 and <= 31) || (a == 192 && b == 168) || a == 169;
    }

    /// <summary>IPv4 在前、IPv6 在后：局域网通常先通，公网 IPv6 作为第二条通路。</summary>
    public static IReadOnlyList<string> LocalHosts()
    {
        var v4 = new List<string>();
        var v6 = new List<string>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up
                || nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
            foreach (var address in nic.GetIPProperties().UnicastAddresses)
            {
                var ip = address.Address;
                if (IPAddress.IsLoopback(ip) || ip.IsIPv6LinkLocal || ip.IsIPv6Multicast) continue;
                var literal = ip.ToString().Split('%')[0];
                var list = ip.AddressFamily == AddressFamily.InterNetwork ? v4 : v6;
                if (!list.Contains(literal)) list.Add(literal);
            }
        }

        return v4.Concat(v6).ToList();
    }

    public static string SanitizeFileName(string name)
    {
        var baseName = name.Replace('\\', '/').Split('/').Last();
        var chars = baseName.Select(c =>
            char.IsLetterOrDigit(c) || ".-_ ()[]".Contains(c) ? c : '_').ToArray();
        var cleaned = new string(chars).Trim('.', ' ');
        if (cleaned.Length > 100) cleaned = cleaned[..100];
        return cleaned.Length == 0 ? "file" : cleaned;
    }
}
