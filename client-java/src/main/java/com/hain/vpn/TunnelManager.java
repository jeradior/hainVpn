package com.hain.vpn;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 설치된 WireGuard for Windows 의 wireguard.exe 로 터널 서비스를 등록/해제합니다.
 * 서비스 이름은 C# 클라이언트와 같은 "WireGuardTunnel$hain" 입니다.
 *
 * <p>C# 버전의 임베디드(tunnel.dll) 방식은 Windows 서비스 진입점을 직접 구현해야 해서
 * 순수 Java 로는 지원하지 않습니다. 다만 C# 버전이 임베디드로 등록한 서비스도
 * 상태 확인과 연결 해제는 이 클래스로 할 수 있습니다.
 */
final class TunnelManager {

    static final String SERVICE_NAME = "WireGuardTunnel$" + ConfigStore.TUNNEL_NAME;

    /** sc query 의 STATE 줄. 레이블은 언어별로 다르지만(예: "상태") 숫자와 영문 상태명은 같습니다. */
    private static final Pattern SC_STATE =
            Pattern.compile("\\b([1-7])\\s+(STOPPED|START_PENDING|STOP_PENDING|RUNNING|CONTINUE_PENDING|PAUSE_PENDING|PAUSED)\\b");

    /** ERROR_SERVICE_DOES_NOT_EXIST */
    private static final int SERVICE_NOT_FOUND = 1060;

    static Optional<Path> officialWireGuardExe() {
        for (String env : new String[] {"ProgramFiles", "ProgramW6432"}) {
            String pf = System.getenv(env);
            if (pf == null) continue;
            Path p = Path.of(pf, "WireGuard", "wireguard.exe");
            if (Files.isRegularFile(p)) return Optional.of(p);
        }
        return Optional.empty();
    }

    static String backendName() {
        return officialWireGuardExe().isPresent() ? "WireGuard for Windows" : "엔진 없음";
    }

    TunnelState getState() {
        if (!ConfigStore.hasConfig()) return TunnelState.NO_CONFIG;
        try {
            ProcessRunner.Result r = ProcessRunner.run(10, "sc.exe", "query", SERVICE_NAME);
            if (r.exitCode() != 0) return TunnelState.DISCONNECTED; // 1060: 서비스 없음
            return parseScState(r.output());
        } catch (IOException e) {
            return TunnelState.DISCONNECTED;
        }
    }

    static TunnelState parseScState(String scOutput) {
        Matcher m = SC_STATE.matcher(scOutput);
        if (!m.find()) return TunnelState.DISCONNECTED;
        return switch (m.group(2)) {
            case "RUNNING" -> TunnelState.CONNECTED;
            case "START_PENDING", "CONTINUE_PENDING" -> TunnelState.CONNECTING;
            case "STOP_PENDING" -> TunnelState.DISCONNECTING;
            default -> TunnelState.DISCONNECTED;
        };
    }

    void connect() throws IOException {
        if (!ConfigStore.hasConfig()) throw new IOException("먼저 설정 파일을 가져오세요.");
        Path wg = officialWireGuardExe().orElseThrow(() -> new IOException(
                "WireGuard 엔진을 찾을 수 없습니다.\n"
                        + "https://www.wireguard.com/install/ 에서 WireGuard for Windows 를 설치하세요."));

        // 이전에 남은 서비스가 있으면 정리
        removeService();
        ProcessRunner.runChecked(60, wg.toString(), "/installtunnelservice", ConfigStore.configPath().toString());
    }

    void disconnect() throws IOException {
        removeService();
    }

    private static void removeService() throws IOException {
        ProcessRunner.Result q = ProcessRunner.run(10, "sc.exe", "query", SERVICE_NAME);
        if (q.exitCode() == SERVICE_NOT_FOUND) return;

        // 공식 클라이언트 방식: /uninstalltunnelservice 가 서비스 중지·삭제까지 처리합니다.
        Optional<Path> wg = officialWireGuardExe();
        if (wg.isPresent()) {
            ProcessRunner.run(60, wg.get().toString(), "/uninstalltunnelservice", ConfigStore.TUNNEL_NAME);
            if (waitUntilGone(15)) return;
        }

        // 임베디드 방식으로 등록됐거나 위 방법이 실패한 경우: sc 로 직접 정리
        ProcessRunner.run(30, "sc.exe", "stop", SERVICE_NAME);
        for (int i = 0; i < 30 && parseScState(ProcessRunner.run(10, "sc.exe", "query", SERVICE_NAME).output())
                != TunnelState.DISCONNECTED; i++) {
            sleep(1000);
        }
        ProcessRunner.Result del = ProcessRunner.run(30, "sc.exe", "delete", SERVICE_NAME);
        if (del.exitCode() != 0 && del.exitCode() != SERVICE_NOT_FOUND) {
            throw new IOException("터널 서비스를 제거하지 못했습니다 (코드 " + del.exitCode() + ")\n" + del.output());
        }
    }

    private static boolean waitUntilGone(int seconds) throws IOException {
        for (int i = 0; i < seconds * 2; i++) {
            if (ProcessRunner.run(10, "sc.exe", "query", SERVICE_NAME).exitCode() == SERVICE_NOT_FOUND) return true;
            sleep(500);
        }
        return false;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
