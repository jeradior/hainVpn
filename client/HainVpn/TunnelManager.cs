using System.Diagnostics;
using System.ServiceProcess;

namespace HainVpn;

internal enum TunnelState { NoConfig, Disconnected, Connecting, Connected, Disconnecting }

/// <summary>
/// WireGuard 터널 서비스를 설치/시작/중지합니다. 두 가지 방식을 지원합니다.
///  1) 임베디드 방식: 실행 파일 옆에 tunnel.dll + wireguard.dll 이 있으면 HainVpn.exe 자체를 서비스로 등록
///  2) 공식 클라이언트 방식: 설치된 WireGuard for Windows 의 wireguard.exe /installtunnelservice 사용
/// 어느 쪽이든 서비스 이름은 "WireGuardTunnel$hain" 으로 같습니다.
/// </summary>
internal sealed class TunnelManager
{
    public static string ServiceName => "WireGuardTunnel$" + ConfigStore.TunnelName;

    private static string AppDir => AppContext.BaseDirectory;

    public static bool EmbeddedAvailable =>
        File.Exists(Path.Combine(AppDir, "tunnel.dll")) && File.Exists(Path.Combine(AppDir, "wireguard.dll"));

    public static string? OfficialWireGuardExe
    {
        get
        {
            string pf = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            string path = Path.Combine(pf, "WireGuard", "wireguard.exe");
            return File.Exists(path) ? path : null;
        }
    }

    public static string BackendName =>
        EmbeddedAvailable ? "내장 엔진 (tunnel.dll)"
        : OfficialWireGuardExe != null ? "WireGuard for Windows"
        : "엔진 없음";

    public TunnelState GetState()
    {
        if (!ConfigStore.HasConfig) return TunnelState.NoConfig;
        try
        {
            using var sc = new ServiceController(ServiceName);
            return sc.Status switch
            {
                ServiceControllerStatus.Running => TunnelState.Connected,
                ServiceControllerStatus.StartPending => TunnelState.Connecting,
                ServiceControllerStatus.StopPending => TunnelState.Disconnecting,
                _ => TunnelState.Disconnected,
            };
        }
        catch (InvalidOperationException)
        {
            // 서비스가 등록되어 있지 않음
            return TunnelState.Disconnected;
        }
    }

    public void Connect()
    {
        if (!ConfigStore.HasConfig) throw new InvalidOperationException("먼저 설정 파일을 가져오세요.");

        // 이전에 남은 서비스가 있으면 정리
        RemoveService();

        if (EmbeddedAvailable)
        {
            InstallEmbeddedService();
        }
        else if (OfficialWireGuardExe is string wg)
        {
            Run(wg, "/installtunnelservice", ConfigStore.ConfigPath);
        }
        else
        {
            throw new InvalidOperationException(
                "WireGuard 엔진을 찾을 수 없습니다.\n" +
                "https://www.wireguard.com/install/ 에서 WireGuard for Windows 를 설치하거나,\n" +
                "tunnel.dll / wireguard.dll 을 HainVpn.exe 와 같은 폴더에 두세요.");
        }
    }

    public void Disconnect() => RemoveService();

    private static void InstallEmbeddedService()
    {
        string exe = Environment.ProcessPath ?? Path.Combine(AppDir, "HainVpn.exe");
        string binPath = $"\"{exe}\" /service \"{ConfigStore.ConfigPath}\"";

        Run("sc.exe", "create", ServiceName,
            "binPath=", binPath,
            "type=", "own",
            "start=", "demand",
            "error=", "normal",
            "depend=", "Nsi/TcpIp",
            "DisplayName=", "HAIN VPN: " + ConfigStore.TunnelName);
        // tunnel.dll 문서상 필수: SERVICE_SID_TYPE_UNRESTRICTED
        Run("sc.exe", "sidtype", ServiceName, "unrestricted");
        Run("sc.exe", "description", ServiceName, "HAIN VPN WireGuard 터널");

        using var sc = new ServiceController(ServiceName);
        sc.Start();
    }

    private static void RemoveService()
    {
        using (var sc = new ServiceController(ServiceName))
        {
            try
            {
                if (sc.Status != ServiceControllerStatus.Stopped && sc.Status != ServiceControllerStatus.StopPending)
                    sc.Stop();
                sc.WaitForStatus(ServiceControllerStatus.Stopped, TimeSpan.FromSeconds(30));
            }
            catch (InvalidOperationException)
            {
                return; // 서비스 없음
            }
            catch (System.ServiceProcess.TimeoutException)
            {
                // 계속 진행해서 삭제 시도
            }
        }
        // 공식 클라이언트로 설치된 서비스도 sc delete 로 제거 가능합니다.
        Run("sc.exe", "delete", ServiceName);
    }

    private static void Run(string file, params string[] args)
    {
        var psi = new ProcessStartInfo(file)
        {
            CreateNoWindow = true,
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        foreach (var a in args) psi.ArgumentList.Add(a);

        using var p = Process.Start(psi) ?? throw new InvalidOperationException($"{file} 실행 실패");
        string stdout = p.StandardOutput.ReadToEnd();
        string stderr = p.StandardError.ReadToEnd();
        if (!p.WaitForExit(60_000))
        {
            p.Kill();
            throw new InvalidOperationException($"{file} 응답 시간 초과");
        }
        if (p.ExitCode != 0)
            throw new InvalidOperationException($"{file} {string.Join(' ', args)}\n실패 (코드 {p.ExitCode})\n{stdout}{stderr}".Trim());
    }
}
