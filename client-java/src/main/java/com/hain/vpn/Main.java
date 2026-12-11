package com.hain.vpn;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** HAIN VPN Java 클라이언트 진입점 */
public final class Main {

    private static FileLock instanceLock; // 프로세스가 끝날 때까지 유지

    private Main() {}

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // 기본 룩앤필 사용
        }

        if (!System.getProperty("os.name", "").toLowerCase().contains("windows")) {
            JOptionPane.showMessageDialog(null, "HAIN VPN Java 클라이언트는 Windows 전용입니다.",
                    "HAIN VPN", JOptionPane.ERROR_MESSAGE);
            return;
        }

        boolean elevatedAttempt = Arrays.asList(args).contains(Elevation.ELEVATED_FLAG);
        if (!Elevation.isAdmin()) {
            if (!elevatedAttempt && Elevation.relaunchAsAdmin(args)) return; // 관리자 권한 창이 새로 뜸
            JOptionPane.showMessageDialog(null,
                    "관리자 권한이 필요합니다. (터널 서비스 등록과 설정 파일 보호에 필요)\n"
                            + "프로그램을 다시 실행해서 사용자 계정 컨트롤(UAC) 창에서 '예'를 누르세요.",
                    "HAIN VPN", JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (!acquireSingleInstance()) {
            JOptionPane.showMessageDialog(null,
                    "HAIN VPN 이 이미 실행 중입니다. 작업 표시줄 알림 영역을 확인하세요.",
                    "HAIN VPN", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        SwingUtilities.invokeLater(() -> new MainWindow().start());
    }

    /** C# 버전의 전역 Mutex 대신 파일 잠금으로 중복 실행을 막습니다. */
    private static boolean acquireSingleInstance() {
        try {
            Path lockFile = Path.of(System.getProperty("java.io.tmpdir"), "HainVpn-java.lock");
            FileChannel ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            instanceLock = ch.tryLock();
            return instanceLock != null;
        } catch (IOException e) {
            return true; // 잠금 실패 시에는 실행을 막지 않음
        }
    }
}
