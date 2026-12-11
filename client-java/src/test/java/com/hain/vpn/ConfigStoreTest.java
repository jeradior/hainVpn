package com.hain.vpn;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ConfigStoreTest {

    // 테스트용 가짜 키 (44자 Base64 형식만 맞춘 값)
    private static final String KEY = "A".repeat(43) + "=";

    private static final String VALID = """
            [Interface]
            PrivateKey = %s
            Address = 10.66.66.2/32
            DNS = 1.1.1.1

            [Peer]
            PublicKey = %s
            Endpoint = 203.0.113.10:51820
            AllowedIPs = 0.0.0.0/0, ::/0
            """.formatted(KEY, KEY);

    @Test
    void validConfigPasses() {
        assertDoesNotThrow(() -> ConfigStore.validate(VALID));
    }

    @Test
    void missingPeerFails() {
        String text = VALID.substring(0, VALID.indexOf("[Peer]"));
        var e = assertThrows(IllegalArgumentException.class, () -> ConfigStore.validate(text));
        assertTrue(e.getMessage().contains("[Peer]"));
    }

    @Test
    void badPrivateKeyFails() {
        String text = VALID.replaceFirst("PrivateKey = \\S+", "PrivateKey = short");
        assertThrows(IllegalArgumentException.class, () -> ConfigStore.validate(text));
    }

    @Test
    void missingEndpointPortFails() {
        String text = VALID.replace("203.0.113.10:51820", "203.0.113.10");
        assertThrows(IllegalArgumentException.class, () -> ConfigStore.validate(text));
    }

    @Test
    void postUpScriptRejected() {
        String text = VALID.replace("DNS = 1.1.1.1", "DNS = 1.1.1.1\nPostUp = iptables -A FORWARD");
        var e = assertThrows(IllegalArgumentException.class, () -> ConfigStore.validate(text));
        assertTrue(e.getMessage().contains("PostUp"));
    }
}
