package com.hain.vpn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TunnelManagerTest {

    private static String scOutput(String label, String state) {
        return """
                SERVICE_NAME: WireGuardTunnel$hain
                        TYPE               : 10  WIN32_OWN_PROCESS
                        %s              : %s
                                                (STOPPABLE, NOT_PAUSABLE, IGNORES_SHUTDOWN)
                        WIN32_EXIT_CODE    : 0  (0x0)
                """.formatted(label, state);
    }

    @Test
    void parsesEnglishOutput() {
        assertEquals(TunnelState.CONNECTED, TunnelManager.parseScState(scOutput("STATE", "4  RUNNING")));
        assertEquals(TunnelState.DISCONNECTED, TunnelManager.parseScState(scOutput("STATE", "1  STOPPED")));
        assertEquals(TunnelState.CONNECTING, TunnelManager.parseScState(scOutput("STATE", "2  START_PENDING")));
        assertEquals(TunnelState.DISCONNECTING, TunnelManager.parseScState(scOutput("STATE", "3  STOP_PENDING")));
    }

    @Test
    void parsesKoreanOutput() {
        // 한국어 Windows 는 레이블만 "상태" 로 바뀌고 상태값은 영문 그대로입니다.
        assertEquals(TunnelState.CONNECTED, TunnelManager.parseScState(scOutput("상태", "4  RUNNING")));
    }

    @Test
    void typeLineIsNotMistakenForState() {
        // TYPE 줄의 "10  WIN32_OWN_PROCESS" 를 상태로 읽으면 안 됩니다.
        assertEquals(TunnelState.DISCONNECTED, TunnelManager.parseScState("TYPE : 10  WIN32_OWN_PROCESS"));
    }
}
