package com.hain.vpn;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Path2D;
import javax.swing.JComponent;

/**
 * 작업 관리자 네트워크 그래프처럼 최근 60초의 받기/보내기 속도를 오른쪽에서 왼쪽으로 흘려 보여 줍니다.
 * 받기는 채운 영역 + 실선, 보내기는 점선입니다. 세로축은 최대값에 맞춰 1·2·5 단위로 자동 조정됩니다.
 * 모든 메서드는 EDT 에서 호출합니다.
 */
final class SpeedGraph extends JComponent {

    static final int SECONDS = 60;
    static final Color RX_COLOR = new Color(17, 125, 187);
    static final Color TX_COLOR = new Color(196, 90, 0);
    private static final Color GRID = new Color(217, 234, 244);
    private static final Color BORDER = new Color(17, 125, 187);
    private static final double MIN_SCALE = 100_000; // 100 Kbps

    private final double[] rx = new double[SECONDS];
    private final double[] tx = new double[SECONDS];
    private int count;   // 채워진 샘플 수 (최대 SECONDS)
    private int head;    // 다음에 쓸 위치
    private int scroll;  // 격자를 데이터와 함께 흘리기 위한 오프셋

    SpeedGraph() {
        setPreferredSize(new Dimension(320, 120));
        setFont(new Font("Malgun Gothic", Font.PLAIN, 11));
    }

    void add(double rxBps, double txBps) {
        rx[head] = rxBps;
        tx[head] = txBps;
        head = (head + 1) % SECONDS;
        count = Math.min(count + 1, SECONDS);
        scroll = (scroll + 1) % 6;
        repaint();
    }

    void clear() {
        count = 0;
        head = 0;
        repaint();
    }

    /** i = 0 이 가장 오래된 값, count-1 이 최신 값 */
    private double at(double[] data, int i) {
        return data[(head - count + i + SECONDS) % SECONDS];
    }

    double scaleMax() {
        double max = MIN_SCALE;
        for (int i = 0; i < count; i++) max = Math.max(max, Math.max(at(rx, i), at(tx, i)));
        return niceCeil(max);
    }

    /** 1, 2, 5 × 10^n 중 v 이상인 가장 작은 값 */
    static double niceCeil(double v) {
        double exp = Math.pow(10, Math.floor(Math.log10(v)));
        for (double m : new double[] {1, 2, 5, 10}) {
            if (m * exp >= v) return m * exp;
        }
        return 10 * exp;
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int labelH = g.getFontMetrics().getHeight();
            int x0 = 0, y0 = labelH, w = getWidth() - 1, h = getHeight() - 2 * labelH;
            if (w <= 10 || h <= 10) return;
            double max = scaleMax();

            g.setColor(Color.WHITE);
            g.fillRect(x0, y0, w, h);

            // 격자: 가로 10칸, 세로 10초 간격(데이터와 함께 왼쪽으로 흐름)
            g.setColor(GRID);
            for (int i = 1; i < 10; i++) {
                int y = y0 + h * i / 10;
                g.drawLine(x0, y, x0 + w, y);
            }
            double step = w / (double) (SECONDS - 1);
            for (int s = SECONDS - 1 - scroll; s > 0; s -= 6) {
                int x = (int) Math.round(x0 + s * step);
                g.drawLine(x, y0, x, y0 + h);
            }

            if (count >= 2) {
                Path2D rxLine = series(rx, x0, y0, w, h, max, step);
                Path2D rxArea = new Path2D.Double(rxLine);
                rxArea.lineTo(x0 + w, y0 + h);
                rxArea.lineTo(x0 + w - (count - 1) * step, y0 + h);
                rxArea.closePath();
                g.setColor(new Color(RX_COLOR.getRed(), RX_COLOR.getGreen(), RX_COLOR.getBlue(), 40));
                g.fill(rxArea);
                g.setColor(RX_COLOR);
                g.setStroke(new BasicStroke(1.5f));
                g.draw(rxLine);

                Stroke dashed = new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[] {4f, 3f}, 0f);
                g.setColor(TX_COLOR);
                g.setStroke(dashed);
                g.draw(series(tx, x0, y0, w, h, max, step));
            }

            g.setStroke(new BasicStroke(1f));
            g.setColor(BORDER);
            g.drawRect(x0, y0, w, h);

            // 축 레이블
            g.setColor(Color.GRAY);
            int asc = g.getFontMetrics().getAscent();
            g.drawString("처리량", x0, asc);
            String maxText = TrafficMonitor.formatBits(max);
            g.drawString(maxText, x0 + w - g.getFontMetrics().stringWidth(maxText), asc);
            g.drawString(SECONDS + "초", x0, y0 + h + asc);
            g.drawString("0", x0 + w - g.getFontMetrics().stringWidth("0"), y0 + h + asc);
        } finally {
            g.dispose();
        }
    }

    private Path2D series(double[] data, int x0, int y0, int w, int h, double max, double step) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < count; i++) {
            double x = x0 + w - (count - 1 - i) * step;
            double y = y0 + h - Math.min(1.0, at(data, i) / max) * h;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        return p;
    }
}
