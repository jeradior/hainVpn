using System.Runtime.InteropServices;

namespace HainVpn;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        // 임베디드 모드: 서비스 관리자가 "HainVpn.exe /service <conf>" 로 이 프로그램을 실행합니다.
        // 이때는 UI 없이 tunnel.dll 에 제어를 넘깁니다.
        if (args.Length >= 2 && args[0] == "/service")
        {
            return EmbeddedTunnel.RunService(args[1]) ? 0 : 1;
        }

        using var mutex = new Mutex(true, @"Global\HainVpn.SingleInstance", out bool isFirst);
        if (!isFirst)
        {
            MessageBox.Show("HAIN VPN 이 이미 실행 중입니다. 작업 표시줄 알림 영역을 확인하세요.",
                "HAIN VPN", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return 0;
        }

        ApplicationConfiguration.Initialize();
        Application.Run(new MainForm());
        return 0;
    }
}

/// <summary>tunnel.dll (wireguard-windows embeddable-dll-service) 진입점</summary>
internal static class EmbeddedTunnel
{
    [DllImport("tunnel.dll", EntryPoint = "WireGuardTunnelService", CallingConvention = CallingConvention.Cdecl)]
    private static extern bool WireGuardTunnelService([MarshalAs(UnmanagedType.LPWStr)] string configFile);

    public static bool RunService(string configFile) => WireGuardTunnelService(configFile);
}
