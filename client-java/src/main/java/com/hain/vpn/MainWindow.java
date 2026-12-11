package com.hain.vpn;

import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;

/** 메인 창 + 알림 영역(트레이) 아이콘. C# MainForm 과 같은 동작을 합니다. */
final class MainWindow {

    private static final String FONT = "Malgun Gothic"; // 맑은 고딕
    private static final Color GREEN = new Color(0, 150, 70);
    private static final Color ORANGE = new Color(255, 140, 0);

    private final TunnelManager tunnel = new TunnelManager();
    private final TrafficMonitor traffic = new TrafficMonitor(); // 작업 스레드에서만 사용

    /** sc.exe / wireguard.exe 호출은 모두 이 스레드 하나에서 차례로 실행합니다 (UI 멈춤 방지, 동시 실행 방지). */
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "hainvpn-worker");
        t.setDaemon(true);
        return t;
    });

    private final JFrame frame = new JFrame("HAIN VPN");
    private final JLabel statusLabel = new JLabel("확인 중...", SwingConstants.CENTER);
    private final JLabel infoLabel = new JLabel(" ", SwingConstants.CENTER);
    private final JButton importButton = new JButton("설정 가져오기");
    private final JButton connectButton = new JButton("연결");
    private final SpeedGraph graph = new SpeedGraph();
    private final JLabel rxLabel = new JLabel(" ");
    private final JLabel txLabel = new JLabel(" ");

    private final Image iconOn = makeIcon(new Color(0, 170, 80));
    private final Image iconOff = makeIcon(Color.GRAY);
    private final Image iconBusy = makeIcon(ORANGE);

    private TrayIcon trayIcon;
    private final MenuItem trayToggle = new MenuItem("연결");

    // 아래 필드는 EDT 에서만 읽고 씁니다.
    private TunnelState lastState;
    private boolean busy;

    void start() {
        buildWindow();
        buildTray();
        worker.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
        frame.setVisible(true);
    }

    private void buildWindow() {
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setResizable(false);
        frame.setIconImages(List.of(iconOff));

        statusLabel.setFont(new Font(FONT, Font.BOLD, 22));
        infoLabel.setFont(new Font(FONT, Font.PLAIN, 12));
        importButton.setFont(new Font(FONT, Font.PLAIN, 12));
        connectButton.setFont(new Font(FONT, Font.PLAIN, 12));

        JPanel labels = new JPanel(new GridLayout(2, 1));
        labels.add(statusLabel);
        labels.add(infoLabel);

        // 실시간 속도 그래프 + 범례
        rxLabel.setFont(new Font(FONT, Font.PLAIN, 12));
        txLabel.setFont(new Font(FONT, Font.PLAIN, 12));
        rxLabel.setForeground(SpeedGraph.RX_COLOR);
        txLabel.setForeground(SpeedGraph.TX_COLOR);
        JPanel legend = new JPanel(new GridLayout(2, 1));
        legend.add(rxLabel);
        legend.add(txLabel);
        JPanel graphPanel = new JPanel(new BorderLayout(0, 4));
        graphPanel.setBorder(BorderFactory.createEmptyBorder(8, 0, 4, 0));
        graphPanel.add(graph, BorderLayout.CENTER);
        graphPanel.add(legend, BorderLayout.SOUTH);
        showTraffic(null, false);

        JPanel center = new JPanel(new BorderLayout());
        center.add(labels, BorderLayout.NORTH);
        center.add(graphPanel, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 6));
        importButton.setPreferredSize(new java.awt.Dimension(130, 36));
        connectButton.setPreferredSize(new java.awt.Dimension(130, 36));
        buttons.add(importButton);
        buttons.add(connectButton);

        JPanel root = new JPanel(new BorderLayout());
        root.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        root.add(center, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);
        frame.setContentPane(root);
        frame.setSize(400, 420);
        frame.setLocationRelativeTo(null);

        importButton.addActionListener(e -> importConfig());
        connectButton.addActionListener(e -> toggle());

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (trayIcon != null) {
                    // X 버튼은 트레이로 숨기기. 터널은 서비스로 돌아가므로 창을 닫아도 연결은 유지됩니다.
                    frame.setVisible(false);
                    trayIcon.displayMessage("HAIN VPN", "알림 영역에서 계속 실행 중입니다.", TrayIcon.MessageType.INFO);
                } else {
                    exit();
                }
            }
        });
    }

    private void buildTray() {
        if (!SystemTray.isSupported()) return;

        PopupMenu menu = new PopupMenu();
        trayToggle.addActionListener(e -> SwingUtilities.invokeLater(this::toggle));
        MenuItem open = new MenuItem("창 열기");
        open.addActionListener(e -> SwingUtilities.invokeLater(this::showWindow));
        MenuItem quit = new MenuItem("종료");
        quit.addActionListener(e -> SwingUtilities.invokeLater(this::exit));
        menu.add(trayToggle);
        menu.add(open);
        menu.addSeparator();
        menu.add(quit);

        trayIcon = new TrayIcon(iconOff, "HAIN VPN", menu);
        trayIcon.setImageAutoSize(true);
        trayIcon.addActionListener(e -> SwingUtilities.invokeLater(this::showWindow)); // 더블클릭
        try {
            SystemTray.getSystemTray().add(trayIcon);
        } catch (AWTException e) {
            trayIcon = null;
        }
    }

    private void showWindow() {
        frame.setVisible(true);
        frame.setExtendedState(Frame.NORMAL);
        frame.toFront();
        frame.requestFocus();
    }

    private void exit() {
        worker.shutdownNow();
        if (trayIcon != null) SystemTray.getSystemTray().remove(trayIcon);
        frame.dispose();
        System.exit(0);
    }

    // ---------------------------------------------------------------- 동작

    private void importConfig() {
        if (lastState == TunnelState.CONNECTED || lastState == TunnelState.CONNECTING) {
            JOptionPane.showMessageDialog(frame, "연결을 끊은 뒤 설정을 바꾸세요.", "HAIN VPN", JOptionPane.WARNING_MESSAGE);
            return;
        }

        JFileChooser chooser = new JFileChooser(defaultDir());
        chooser.setDialogTitle("WireGuard 설정 파일 선택");
        chooser.setFileFilter(new FileNameExtensionFilter("WireGuard 설정 (*.conf)", "conf"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        Path source = chooser.getSelectedFile().toPath();

        try {
            ConfigStore.importFrom(source);
            int answer = JOptionPane.showConfirmDialog(frame,
                    "설정을 가져왔습니다.\n\n원본 파일에는 개인키가 들어 있습니다. 원본을 삭제할까요?",
                    "HAIN VPN", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (answer == JOptionPane.YES_OPTION) Files.deleteIfExists(source);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(frame, "설정 파일을 가져오지 못했습니다.\n\n" + ex.getMessage(),
                    "HAIN VPN", JOptionPane.ERROR_MESSAGE);
        }
        lastState = null;
        worker.execute(this::poll);
    }

    private void toggle() {
        if (busy || lastState == null) return;
        if (lastState == TunnelState.NO_CONFIG) {
            showWindow();
            importConfig();
            return;
        }

        boolean connect = lastState == TunnelState.DISCONNECTED;
        busy = true;
        setBusyUi(connect ? "연결 중..." : "연결 해제 중...");
        worker.execute(() -> {
            Exception error = null;
            try {
                if (connect) tunnel.connect();
                else tunnel.disconnect();
            } catch (Exception ex) {
                error = ex;
            }
            Exception err = error;
            SwingUtilities.invokeLater(() -> {
                busy = false;
                lastState = null;
                if (err != null) {
                    showWindow();
                    JOptionPane.showMessageDialog(frame, err.getMessage(), "HAIN VPN 오류", JOptionPane.ERROR_MESSAGE);
                }
            });
            poll();
        });
    }

    // ---------------------------------------------------------------- 상태 표시

    /** 작업 스레드에서 상태를 조회하고 EDT 에서 화면을 갱신합니다. */
    private void poll() {
        TunnelState state = tunnel.getState();
        String endpoint = ConfigStore.readEndpoint().orElse("-");
        String backend = TunnelManager.backendName();

        TrafficMonitor.Sample sample = null;
        boolean connected = state == TunnelState.CONNECTED;
        if (connected) sample = traffic.sample().orElse(null);
        else traffic.reset();
        TrafficMonitor.Sample s = sample;

        SwingUtilities.invokeLater(() -> {
            applyState(state, endpoint, backend);
            showTraffic(s, connected);
        });
    }

    /** 그래프와 범례 갱신. 연결 중이 아니면 그래프를 비웁니다. */
    private void showTraffic(TrafficMonitor.Sample s, boolean connected) {
        if (!connected) {
            graph.clear();
            rxLabel.setText("▼ 받기  -");
            txLabel.setText("▲ 보내기  -");
            return;
        }
        if (s == null) {
            if (TrafficMonitor.wgExe().isEmpty()) {
                rxLabel.setText("wg.exe 를 찾지 못해 속도를 표시할 수 없습니다.");
                txLabel.setText(" ");
            }
            return; // 첫 측정은 기준값만 잡음
        }
        graph.add(s.rxBitsPerSec(), s.txBitsPerSec());
        rxLabel.setText("▼ 받기  " + TrafficMonitor.formatBits(s.rxBitsPerSec())
                + "   (누적 " + TrafficMonitor.formatBytes(s.rxTotal()) + ")");
        txLabel.setText("▲ 보내기  " + TrafficMonitor.formatBits(s.txBitsPerSec())
                + "   (누적 " + TrafficMonitor.formatBytes(s.txTotal()) + ")");
        if (trayIcon != null) {
            trayIcon.setToolTip("HAIN VPN - 연결됨\n▼ " + TrafficMonitor.formatBits(s.rxBitsPerSec())
                    + "  ▲ " + TrafficMonitor.formatBits(s.txBitsPerSec()));
        }
    }

    private void applyState(TunnelState state, String endpoint, String backend) {
        if (busy || state == lastState) return;

        boolean notify = isStable(lastState) && isStable(state);
        lastState = state;

        infoLabel.setText("<html><div style='text-align:center'>서버: " + escape(endpoint)
                + "<br>엔진: " + escape(backend) + "</div></html>");

        String text;
        Color color;
        Image icon;
        String button;
        boolean enabled;
        switch (state) {
            case NO_CONFIG -> { text = "설정 없음"; color = Color.GRAY; icon = iconOff; button = "연결"; enabled = false; }
            case CONNECTED -> { text = "연결됨"; color = GREEN; icon = iconOn; button = "연결 해제"; enabled = true; }
            case CONNECTING -> { text = "연결 중..."; color = ORANGE; icon = iconBusy; button = "연결 해제"; enabled = true; }
            case DISCONNECTING -> { text = "연결 해제 중..."; color = ORANGE; icon = iconBusy; button = "연결"; enabled = false; }
            default -> { text = "연결 안 됨"; color = Color.DARK_GRAY; icon = iconOff; button = "연결"; enabled = true; }
        }

        statusLabel.setText(text);
        statusLabel.setForeground(color);
        connectButton.setText(button);
        connectButton.setEnabled(enabled);
        importButton.setEnabled(state == TunnelState.NO_CONFIG || state == TunnelState.DISCONNECTED);
        frame.setIconImages(List.of(icon));
        if (trayIcon != null) {
            trayToggle.setLabel(button);
            trayToggle.setEnabled(enabled);
            trayIcon.setImage(icon);
            trayIcon.setToolTip("HAIN VPN - " + text);
            if (notify) trayIcon.displayMessage("HAIN VPN", text, TrayIcon.MessageType.NONE);
        }
    }

    private void setBusyUi(String text) {
        statusLabel.setText(text);
        statusLabel.setForeground(ORANGE);
        connectButton.setEnabled(false);
        importButton.setEnabled(false);
        frame.setIconImages(List.of(iconBusy));
        if (trayIcon != null) {
            trayToggle.setEnabled(false);
            trayIcon.setImage(iconBusy);
        }
    }

    private static boolean isStable(TunnelState s) {
        return s == TunnelState.CONNECTED || s == TunnelState.DISCONNECTED;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static File defaultDir() {
        File downloads = new File(System.getProperty("user.home"), "Downloads");
        return downloads.isDirectory() ? downloads : null;
    }

    /** 상태 색상의 원형 아이콘을 그려서 만듭니다 (별도 리소스 파일 불필요). */
    static Image makeIcon(Color color) {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(color);
            g.fillOval(2, 2, 28, 28);
            g.setColor(Color.WHITE);
            g.setFont(new Font("Segoe UI", Font.BOLD, 18));
            FontMetrics fm = g.getFontMetrics();
            int x = (32 - fm.stringWidth("H")) / 2;
            int y = (32 - fm.getHeight()) / 2 + fm.getAscent();
            g.drawString("H", x, y);
        } finally {
            g.dispose();
        }
        return img;
    }
}
