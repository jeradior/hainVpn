package com.hain.vpn;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 외부 명령(sc.exe, wireguard.exe, icacls.exe 등)을 창 없이 실행하고 결과를 받습니다. */
final class ProcessRunner {

    record Result(int exitCode, String output) {}

    /** 콘솔 프로그램 출력은 시스템 코드 페이지(한국어 Windows 는 MS949)로 나옵니다. */
    private static final Charset NATIVE = nativeCharset();

    private ProcessRunner() {}

    static Result run(long timeoutSeconds, String... command) throws IOException {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        p.getOutputStream().close();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread reader = Thread.ofVirtual().start(() -> copy(p.getInputStream(), buf));
        try {
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException(command[0] + " 응답 시간 초과");
            }
            reader.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new IOException("중단됨", e);
        }
        return new Result(p.exitValue(), buf.toString(NATIVE).trim());
    }

    /** 종료 코드가 0 이 아니면 예외를 던집니다. */
    static String runChecked(long timeoutSeconds, String... command) throws IOException {
        Result r = run(timeoutSeconds, command);
        if (r.exitCode() != 0) {
            throw new IOException(String.join(" ", List.of(command)) + "\n실패 (코드 " + r.exitCode() + ")\n" + r.output());
        }
        return r.output();
    }

    private static void copy(InputStream in, ByteArrayOutputStream out) {
        try (in) {
            in.transferTo(out);
        } catch (IOException ignored) {
            // 프로세스 종료 시 스트림이 닫히는 경우
        }
    }

    private static Charset nativeCharset() {
        try {
            return Charset.forName(System.getProperty("native.encoding", Charset.defaultCharset().name()));
        } catch (Exception e) {
            return Charset.defaultCharset();
        }
    }
}
