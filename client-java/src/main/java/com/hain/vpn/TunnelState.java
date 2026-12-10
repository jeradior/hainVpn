package com.hain.vpn;

/** 터널 상태. C# 클라이언트와 같은 구분을 씁니다. */
public enum TunnelState {
    NO_CONFIG, DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING
}
