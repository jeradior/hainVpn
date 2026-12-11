package com.hain.vpn;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WireGuard 설정 파일(.conf)을 검사하고 %ProgramData%\HainVpn\hain.conf 에 보관합니다.
 * 폴더 권한은 Administrators / SYSTEM 만 접근하도록 제한합니다 (개인키 보호).
 * C# 클라이언트와 같은 위치·규칙을 써서 두 클라이언트가 설정을 공유합니다.
 */
final class ConfigStore {

    /** 터널 이름. 서비스 이름은 WireGuardTunnel$hain 이 됩니다. */
    static final String TUNNEL_NAME = "hain";

    private static final int FLAGS = Pattern.MULTILINE | Pattern.CASE_INSENSITIVE;
    private static final Pattern ENDPOINT = Pattern.compile("^\\s*Endpoint\\s*=\\s*(\\S+)", FLAGS);

    private ConfigStore() {}

    static Path directory() {
        String programData = System.getenv("ProgramData");
        if (programData == null || programData.isBlank()) programData = "C:\\ProgramData";
        return Path.of(programData, "HainVpn");
    }

    static Path configPath() {
        return directory().resolve(TUNNEL_NAME + ".conf");
    }

    static boolean hasConfig() {
        return Files.isRegularFile(configPath());
    }

    /** 설정 파일을 검사한 뒤 보관 위치로 복사합니다. 문제가 있으면 예외를 던집니다. */
    static void importFrom(Path source) throws IOException {
        String text = Files.readString(source, StandardCharsets.UTF_8);
        validate(text);

        Path dir = directory();
        Files.createDirectories(dir);
        restrictAcl(dir);
        Files.writeString(configPath(), text, StandardCharsets.UTF_8);
    }

    /** 화면 표시용: Endpoint 값 (예: 1.2.3.4:51820) */
    static Optional<String> readEndpoint() {
        if (!hasConfig()) return Optional.empty();
        try {
            Matcher m = ENDPOINT.matcher(Files.readString(configPath(), StandardCharsets.UTF_8));
            return m.find() ? Optional.of(m.group(1)) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** 설정 내용 검사. 문제가 있으면 한국어 메시지로 IllegalArgumentException 을 던집니다. */
    static void validate(String text) {
        require(text, "^\\s*\\[Interface\\]", "[Interface] 섹션이 없습니다.");
        require(text, "^\\s*PrivateKey\\s*=\\s*\\S{44}\\s*$", "[Interface] 의 PrivateKey 가 없거나 형식이 맞지 않습니다.");
        require(text, "^\\s*Address\\s*=", "[Interface] 의 Address 가 없습니다.");
        require(text, "^\\s*\\[Peer\\]", "[Peer] 섹션이 없습니다.");
        require(text, "^\\s*PublicKey\\s*=\\s*\\S{44}\\s*$", "[Peer] 의 PublicKey 가 없거나 형식이 맞지 않습니다.");
        require(text, "^\\s*Endpoint\\s*=\\s*\\S+:\\d+", "[Peer] 의 Endpoint(주소:포트)가 없습니다.");
        // wg-quick 전용 키(PostUp 등)는 Windows 터널 서비스에서 기본적으로 거부되므로 미리 막습니다.
        if (has(text, "^\\s*(PreUp|PostUp|PreDown|PostDown)\\s*=")) {
            throw new IllegalArgumentException("PreUp/PostUp/PreDown/PostDown 스크립트가 들어 있는 설정은 사용할 수 없습니다.");
        }
    }

    private static void require(String text, String regex, String message) {
        if (!has(text, regex)) throw new IllegalArgumentException(message);
    }

    private static boolean has(String text, String regex) {
        return Pattern.compile(regex, FLAGS).matcher(text).find();
    }

    private static void restrictAcl(Path dir) throws IOException {
        // 상속 제거 후 Administrators(S-1-5-32-544), SYSTEM(S-1-5-18) 에만 모든 권한
        ProcessRunner.runChecked(15, "icacls.exe", dir.toString(), "/inheritance:r",
                "/grant:r", "*S-1-5-32-544:(OI)(CI)F",
                "/grant:r", "*S-1-5-18:(OI)(CI)F");
    }
}
