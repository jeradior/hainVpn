package com.hain.vpn;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 관리자 권한 확인과 재실행(UAC).
 * jpackage 로 만든 exe 에는 requireAdministrator 매니페스트를 넣기 어려워서,
 * 시작할 때 권한을 확인하고 없으면 PowerShell Start-Process -Verb RunAs 로 자신을 다시 실행합니다.
 */
final class Elevation {

    static final String ELEVATED_FLAG = "--elevated";

    private Elevation() {}

    /**
     * "fltmc" 와 "net session" 은 관리자 권한일 때만 성공합니다.
     * (net session 은 Server 서비스가 꺼져 있으면 관리자여도 실패하므로 두 가지를 확인합니다.)
     */
    static boolean isAdmin() {
        return succeeds("fltmc.exe") || succeeds("net.exe", "session");
    }

    private static boolean succeeds(String... command) {
        try {
            return ProcessRunner.run(10, command).exitCode() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 관리자 권한으로 자신을 다시 실행합니다.
     * @return 재실행 요청이 성공(사용자가 UAC 에서 "예")하면 true
     */
    static boolean relaunchAsAdmin(String[] args) {
        Optional<List<String>> self = selfCommand();
        if (self.isEmpty()) return false;

        List<String> cmd = new ArrayList<>(self.get());
        for (String a : args) cmd.add(a);
        cmd.add(ELEVATED_FLAG);

        String file = cmd.get(0);
        List<String> rest = cmd.subList(1, cmd.size());

        StringBuilder ps = new StringBuilder("Start-Process -Verb RunAs -FilePath ").append(psQuote(file));
        if (!rest.isEmpty()) {
            ps.append(" -ArgumentList ");
            for (int i = 0; i < rest.size(); i++) {
                if (i > 0) ps.append(',');
                // Start-Process 는 인자를 공백으로 이어 붙이므로 공백이 있는 인자는 큰따옴표로 감쌉니다.
                String a = rest.get(i);
                ps.append(psQuote(a.contains(" ") ? "\"" + a + "\"" : a));
            }
        }
        try {
            return ProcessRunner.run(120, "powershell.exe", "-NoProfile", "-NonInteractive",
                    "-WindowStyle", "Hidden", "-Command", ps.toString()).exitCode() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** 현재 프로그램을 다시 실행할 명령. jpackage 실행 파일이면 그 exe, 아니면 java -cp ... Main */
    private static Optional<List<String>> selfCommand() {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) return Optional.of(List.of(appPath));

        Optional<String> java = ProcessHandle.current().info().command();
        if (java.isEmpty()) return Optional.empty();
        // 콘솔 창이 뜨지 않도록 javaw.exe 를 우선 사용
        Path javaPath = Path.of(java.get());
        Path javaw = javaPath.resolveSibling("javaw.exe");
        String exe = javaw.toFile().isFile() ? javaw.toString() : javaPath.toString();
        return Optional.of(List.of(exe, "-cp", System.getProperty("java.class.path"), Main.class.getName()));
    }

    private static String psQuote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}
