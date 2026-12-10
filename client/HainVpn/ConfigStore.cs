using System.Diagnostics;
using System.Text.RegularExpressions;

namespace HainVpn;

/// <summary>
/// WireGuard 설정 파일(.conf)을 검사하고 %ProgramData%\HainVpn\hain.conf 에 보관합니다.
/// 폴더 권한은 Administrators / SYSTEM 만 접근하도록 제한합니다 (개인키 보호).
/// </summary>
internal static class ConfigStore
{
    /// <summary>터널 이름. 서비스 이름은 WireGuardTunnel$hain 이 됩니다.</summary>
    public const string TunnelName = "hain";

    public static string Directory =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "HainVpn");

    public static string ConfigPath => Path.Combine(Directory, TunnelName + ".conf");

    public static bool HasConfig => File.Exists(ConfigPath);

    /// <summary>설정 파일을 검사한 뒤 보관 위치로 복사합니다. 문제가 있으면 예외를 던집니다.</summary>
    public static void Import(string sourcePath)
    {
        string text = File.ReadAllText(sourcePath);
        Validate(text);

        System.IO.Directory.CreateDirectory(Directory);
        RestrictAcl(Directory);
        File.WriteAllText(ConfigPath, text);
    }

    public static void Delete()
    {
        if (File.Exists(ConfigPath)) File.Delete(ConfigPath);
    }

    /// <summary>화면 표시용: Endpoint 값 (예: 1.2.3.4:51820)</summary>
    public static string? ReadEndpoint()
    {
        if (!HasConfig) return null;
        var m = Regex.Match(File.ReadAllText(ConfigPath), @"^\s*Endpoint\s*=\s*(\S+)", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        return m.Success ? m.Groups[1].Value : null;
    }

    private static void Validate(string text)
    {
        bool Has(string pattern) => Regex.IsMatch(text, pattern, RegexOptions.Multiline | RegexOptions.IgnoreCase);

        if (!Has(@"^\s*\[Interface\]")) throw new InvalidDataException("[Interface] 섹션이 없습니다.");
        if (!Has(@"^\s*PrivateKey\s*=\s*\S{44}\s*$")) throw new InvalidDataException("[Interface] 의 PrivateKey 가 없거나 형식이 맞지 않습니다.");
        if (!Has(@"^\s*Address\s*=")) throw new InvalidDataException("[Interface] 의 Address 가 없습니다.");
        if (!Has(@"^\s*\[Peer\]")) throw new InvalidDataException("[Peer] 섹션이 없습니다.");
        if (!Has(@"^\s*PublicKey\s*=\s*\S{44}\s*$")) throw new InvalidDataException("[Peer] 의 PublicKey 가 없거나 형식이 맞지 않습니다.");
        if (!Has(@"^\s*Endpoint\s*=\s*\S+:\d+")) throw new InvalidDataException("[Peer] 의 Endpoint(주소:포트)가 없습니다.");
        // wg-quick 전용 키(PostUp 등)는 Windows 터널 서비스에서 기본적으로 거부되므로 미리 막습니다.
        if (Has(@"^\s*(PreUp|PostUp|PreDown|PostDown)\s*="))
            throw new InvalidDataException("PreUp/PostUp/PreDown/PostDown 스크립트가 들어 있는 설정은 사용할 수 없습니다.");
    }

    private static void RestrictAcl(string dir)
    {
        // 상속 제거 후 Administrators(S-1-5-32-544), SYSTEM(S-1-5-18) 에만 모든 권한
        var psi = new ProcessStartInfo("icacls.exe")
        {
            CreateNoWindow = true,
            UseShellExecute = false,
        };
        psi.ArgumentList.Add(dir);
        psi.ArgumentList.Add("/inheritance:r");
        psi.ArgumentList.Add("/grant:r");
        psi.ArgumentList.Add("*S-1-5-32-544:(OI)(CI)F");
        psi.ArgumentList.Add("/grant:r");
        psi.ArgumentList.Add("*S-1-5-18:(OI)(CI)F");
        using var p = Process.Start(psi)!;
        p.WaitForExit(10_000);
    }
}
