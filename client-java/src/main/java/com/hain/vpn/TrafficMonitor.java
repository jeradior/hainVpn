package com.hain.vpn;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 터널의 누적 송수신 바이트를 읽어 초당 속도를 계산합니다.
 * WireGuard for Windows 에 들어 있는 wg.exe 의 "wg show hain transfer" 를 사용합니다.
 * 출력 형식: 피어마다 한 줄, "공개키 \t 받은바이트 \t 보낸바이트"
 */
final class TrafficMonitor {

    /** 한 번의 측정 결과. 속도 단위는 bit/s (작업 관리자와 같은 기준). */
    record Sample(double rxBitsPerSec, double txBitsPerSec, long rxTotal, long txTotal) {}

    private long lastRx = -1;
    private long lastTx = -1;
    private long lastNanos;

    static Optional<Path> wgExe() {
        return TunnelManager.officialWireGuardExe()
                .map(p -> p.resolveSibling("wg.exe"))
                .filter(Files::isRegularFile);
    }

    /** 측정을 다시 시작합니다 (연결이 끊기거나 새로 연결될 때). */
    void reset() {
        lastRx = lastTx = -1;
    }

    /**
     * 현재 누적값을 읽고 직전 측정과 비교해 속도를 돌려줍니다.
     * 첫 측정이거나 읽을 수 없으면 empty.
     */
    Optional<Sample> sample() {
        Optional<Path> wg = wgExe();
        if (wg.isEmpty()) return Optional.empty();
        long[] totals;
        try {
            ProcessRunner.Result r = ProcessRunner.run(5, wg.get().toString(), "show", ConfigStore.TUNNEL_NAME, "transfer");
            if (r.exitCode() != 0) return Optional.empty();
            totals = parseTransfer(r.output());
        } catch (IOException e) {
            return Optional.empty();
        }
        return Optional.ofNullable(update(totals[0], totals[1], System.nanoTime()));
    }

    /** 누적값으로 속도를 계산합니다. 테스트를 위해 시간 값을 받습니다. */
    Sample update(long rx, long tx, long nanos) {
        Sample s = null;
        if (lastRx >= 0 && rx >= lastRx && tx >= lastTx && nanos > lastNanos) {
            double sec = (nanos - lastNanos) / 1e9;
            s = new Sample((rx - lastRx) * 8 / sec, (tx - lastTx) * 8 / sec, rx, tx);
        }
        // 카운터가 줄었으면(재연결) 다음 측정부터 다시 계산
        lastRx = rx;
        lastTx = tx;
        lastNanos = nanos;
        return s;
    }

    /** wg show &lt;if&gt; transfer 출력에서 모든 피어의 받은/보낸 바이트 합계를 구합니다. */
    static long[] parseTransfer(String output) {
        long rx = 0, tx = 0;
        for (String line : output.split("\\R")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 3) continue;
            try {
                rx += Long.parseLong(f[f.length - 2]);
                tx += Long.parseLong(f[f.length - 1]);
            } catch (NumberFormatException ignored) {
                // 형식이 다른 줄은 건너뜀
            }
        }
        return new long[] {rx, tx};
    }

    /** 1234567 bit/s → "1.2 Mbps" */
    static String formatBits(double bps) {
        if (bps >= 1e9) return String.format(java.util.Locale.ROOT, "%.1f Gbps", bps / 1e9);
        if (bps >= 1e6) return String.format(java.util.Locale.ROOT, "%.1f Mbps", bps / 1e6);
        if (bps >= 1e3) return String.format(java.util.Locale.ROOT, "%.0f Kbps", bps / 1e3);
        return String.format(java.util.Locale.ROOT, "%.0f bps", bps);
    }

    /** 누적 바이트 → "12.3 MB" */
    static String formatBytes(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
        if (bytes >= 1L << 10) return String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }
}
