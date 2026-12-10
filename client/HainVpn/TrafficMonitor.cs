using System.Net.NetworkInformation;

namespace HainVpn;

/// <summary>
/// WireGuard 터널 어댑터("hain")의 누적 송수신 바이트를 읽어 초당 속도를 계산합니다.
/// wireguard-nt 어댑터 이름은 터널 이름과 같습니다.
/// </summary>
internal sealed class TrafficMonitor
{
    private long _lastRx = -1, _lastTx = -1;
    private DateTime _lastTime;

    public long TotalRx { get; private set; }
    public long TotalTx { get; private set; }

    /// <summary>한 번 측정합니다. 어댑터가 없으면 null, 첫 측정이면 (0, 0).</summary>
    public (double downBps, double upBps)? Sample()
    {
        var nic = FindAdapter();
        if (nic == null)
        {
            Reset();
            return null;
        }

        var stats = nic.GetIPStatistics();
        long rx = stats.BytesReceived, tx = stats.BytesSent;
        var now = DateTime.UtcNow;
        TotalRx = rx;
        TotalTx = tx;

        if (_lastRx < 0 || rx < _lastRx || tx < _lastTx)
        {
            _lastRx = rx; _lastTx = tx; _lastTime = now;
            return (0, 0);
        }

        double sec = Math.Max((now - _lastTime).TotalSeconds, 0.001);
        var result = ((rx - _lastRx) / sec, (tx - _lastTx) / sec);
        _lastRx = rx; _lastTx = tx; _lastTime = now;
        return result;
    }

    public void Reset()
    {
        _lastRx = _lastTx = -1;
        TotalRx = TotalTx = 0;
    }

    private static NetworkInterface? FindAdapter()
    {
        var all = NetworkInterface.GetAllNetworkInterfaces();
        return all.FirstOrDefault(n => n.Name.Equals(ConfigStore.TunnelName, StringComparison.OrdinalIgnoreCase)
                                       && n.OperationalStatus == OperationalStatus.Up)
            ?? all.FirstOrDefault(n => n.Name.Equals(ConfigStore.TunnelName, StringComparison.OrdinalIgnoreCase));
    }

    /// <summary>바이트/초를 사람이 읽기 쉬운 비트/초 문자열로 (작업 관리자와 같은 bps 단위)</summary>
    public static string FormatRate(double bytesPerSec)
    {
        double bits = bytesPerSec * 8;
        return bits switch
        {
            >= 1e9 => $"{bits / 1e9:0.0} Gbps",
            >= 1e6 => $"{bits / 1e6:0.0} Mbps",
            >= 1e3 => $"{bits / 1e3:0} Kbps",
            _ => $"{bits:0} bps",
        };
    }

    public static string FormatBytes(long bytes) => bytes switch
    {
        >= 1L << 30 => $"{bytes / (double)(1L << 30):0.00} GB",
        >= 1L << 20 => $"{bytes / (double)(1L << 20):0.0} MB",
        >= 1L << 10 => $"{bytes / 1024.0:0} KB",
        _ => $"{bytes} B",
    };
}
