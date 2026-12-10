package com.hain.vpn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class TrafficMonitorTest {

    @Test
    void parsesWgTransferOutput() {
        String out = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\t1048576\t524288\r\n"
                + "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=\t10\t20\r\n";
        assertArrayEquals(new long[] {1048586, 524308}, TrafficMonitor.parseTransfer(out));
        assertArrayEquals(new long[] {0, 0}, TrafficMonitor.parseTransfer(""));
    }

    @Test
    void computesBitsPerSecond() {
        TrafficMonitor m = new TrafficMonitor();
        assertNull(m.update(1000, 500, 0)); // 첫 측정은 기준값
        TrafficMonitor.Sample s = m.update(1000 + 125_000, 500 + 12_500, 1_000_000_000L);
        assertNotNull(s);
        assertEquals(1_000_000, s.rxBitsPerSec(), 1e-6); // 125 KB/s = 1 Mbps
        assertEquals(100_000, s.txBitsPerSec(), 1e-6);
    }

    @Test
    void counterResetSkipsOneSample() {
        TrafficMonitor m = new TrafficMonitor();
        m.update(5000, 5000, 0);
        assertNull(m.update(10, 10, 1_000_000_000L)); // 재연결로 카운터가 줄어듦
        assertNotNull(m.update(20, 20, 2_000_000_000L));
    }

    @Test
    void formatsUnits() {
        assertEquals("1.2 Mbps", TrafficMonitor.formatBits(1_234_567));
        assertEquals("300 Kbps", TrafficMonitor.formatBits(300_000));
        assertEquals("12.0 MB", TrafficMonitor.formatBytes(12L << 20));
    }

    @Test
    void graphScaleIsNice() {
        assertEquals(200_000, SpeedGraph.niceCeil(150_000), 1e-6);
        assertEquals(5_000_000, SpeedGraph.niceCeil(3_100_000), 1e-6);
        assertEquals(10_000_000, SpeedGraph.niceCeil(10_000_000), 1e-6);
    }
}
