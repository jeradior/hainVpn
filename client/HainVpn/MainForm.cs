using System.Drawing.Drawing2D;

namespace HainVpn;

/// <summary>메인 창 + 알림 영역(트레이) 아이콘</summary>
internal sealed class MainForm : Form
{
    private readonly TunnelManager _tunnel = new();

    private readonly Label _statusLabel = new() { AutoSize = false, Height = 40, Dock = DockStyle.Top, TextAlign = ContentAlignment.MiddleCenter, Font = new Font("맑은 고딕", 16f, FontStyle.Bold) };
    private readonly Label _infoLabel = new() { AutoSize = false, Height = 60, Dock = DockStyle.Top, TextAlign = ContentAlignment.MiddleCenter, Font = new Font("맑은 고딕", 9f) };
    private readonly Button _importButton = new() { Text = "설정 가져오기", Width = 120, Height = 36 };
    private readonly Button _connectButton = new() { Text = "연결", Width = 120, Height = 36 };
    private readonly NotifyIcon _tray = new() { Text = "HAIN VPN", Visible = true };
    private readonly ToolStripMenuItem _trayToggle = new("연결");
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 1000 };
    private readonly SpeedGraph _graph = new() { Dock = DockStyle.Top, Height = 150 };
    private readonly Label _speedLabel = new() { AutoSize = false, Height = 40, Dock = DockStyle.Top, TextAlign = ContentAlignment.MiddleLeft, Font = new Font("맑은 고딕", 9f) };
    private readonly TrafficMonitor _traffic = new();

    private readonly Icon _iconOn = MakeIcon(Color.FromArgb(0, 170, 80));
    private readonly Icon _iconOff = MakeIcon(Color.Gray);
    private readonly Icon _iconBusy = MakeIcon(Color.Orange);

    private TunnelState _lastState = (TunnelState)(-1);
    private bool _busy;
    private bool _exiting;

    public MainForm()
    {
        Text = "HAIN VPN";
        ClientSize = new Size(360, 400);
        Padding = new Padding(10, 0, 10, 8);
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("맑은 고딕", 9f);

        var buttons = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 50, FlowDirection = FlowDirection.LeftToRight, Padding = new Padding(40, 6, 0, 0) };
        buttons.Controls.Add(_importButton);
        buttons.Controls.Add(_connectButton);

        // Dock=Top 은 나중에 추가한 컨트롤이 위로 갑니다
        Controls.Add(_speedLabel);
        Controls.Add(_graph);
        Controls.Add(buttons);
        Controls.Add(_infoLabel);
        Controls.Add(_statusLabel);

        _importButton.Click += (_, _) => ImportConfig();
        _connectButton.Click += async (_, _) => await ToggleAsync();

        var menu = new ContextMenuStrip();
        _trayToggle.Click += async (_, _) => await ToggleAsync();
        menu.Items.Add(_trayToggle);
        menu.Items.Add("창 열기", null, (_, _) => ShowWindow());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("종료", null, (_, _) => { _exiting = true; Close(); });
        _tray.ContextMenuStrip = menu;
        _tray.DoubleClick += (_, _) => ShowWindow();

        _timer.Tick += (_, _) => { RefreshState(); UpdateTraffic(); };
        _timer.Start();
        RefreshState();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        // X 버튼은 트레이로 숨기기. 터널은 서비스로 돌아가므로 창을 닫아도 연결은 유지됩니다.
        if (!_exiting && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
            _tray.ShowBalloonTip(2000, "HAIN VPN", "알림 영역에서 계속 실행 중입니다.", ToolTipIcon.Info);
            return;
        }
        _timer.Stop();
        _tray.Visible = false;
        base.OnFormClosing(e);
    }

    private void ShowWindow()
    {
        Show();
        WindowState = FormWindowState.Normal;
        Activate();
    }

    private void ImportConfig()
    {
        if (_tunnel.GetState() is TunnelState.Connected or TunnelState.Connecting)
        {
            MessageBox.Show(this, "연결을 끊은 뒤 설정을 바꾸세요.", "HAIN VPN", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }

        using var dlg = new OpenFileDialog
        {
            Title = "WireGuard 설정 파일 선택",
            Filter = "WireGuard 설정 (*.conf)|*.conf|모든 파일 (*.*)|*.*",
        };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;

        try
        {
            ConfigStore.Import(dlg.FileName);
            var answer = MessageBox.Show(this,
                "설정을 가져왔습니다.\n\n원본 파일에는 개인키가 들어 있습니다. 원본을 삭제할까요?",
                "HAIN VPN", MessageBoxButtons.YesNo, MessageBoxIcon.Question);
            if (answer == DialogResult.Yes) File.Delete(dlg.FileName);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "설정 파일을 가져오지 못했습니다.\n\n" + ex.Message, "HAIN VPN", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        _lastState = (TunnelState)(-1);
        RefreshState();
    }

    private async Task ToggleAsync()
    {
        if (_busy) return;
        var state = _tunnel.GetState();
        if (state == TunnelState.NoConfig)
        {
            ShowWindow();
            ImportConfig();
            return;
        }

        bool connect = state is TunnelState.Disconnected;
        _busy = true;
        SetBusyUi(connect ? "연결 중..." : "연결 해제 중...");
        try
        {
            await Task.Run(() =>
            {
                if (connect) _tunnel.Connect();
                else _tunnel.Disconnect();
            });
        }
        catch (Exception ex)
        {
            ShowWindow();
            MessageBox.Show(this, ex.Message, "HAIN VPN 오류", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            _busy = false;
            _lastState = (TunnelState)(-1);
            RefreshState();
        }
    }

    private void SetBusyUi(string text)
    {
        _statusLabel.Text = text;
        _statusLabel.ForeColor = Color.DarkOrange;
        _connectButton.Enabled = _importButton.Enabled = _trayToggle.Enabled = false;
        _tray.Icon = _iconBusy;
        Icon = _iconBusy;
    }

    private void RefreshState()
    {
        if (_busy) return;
        var state = _tunnel.GetState();
        if (state == _lastState) return;

        bool notify = (_lastState is TunnelState.Connected or TunnelState.Disconnected)
                      && (state is TunnelState.Connected or TunnelState.Disconnected);
        _lastState = state;

        string endpoint = ConfigStore.ReadEndpoint() ?? "-";
        _infoLabel.Text = $"서버: {endpoint}\n엔진: {TunnelManager.BackendName}";

        (string text, Color color, Icon icon, string button, bool enabled) ui = state switch
        {
            TunnelState.NoConfig => ("설정 없음", Color.Gray, _iconOff, "연결", false),
            TunnelState.Connected => ("연결됨", Color.FromArgb(0, 150, 70), _iconOn, "연결 해제", true),
            TunnelState.Connecting => ("연결 중...", Color.DarkOrange, _iconBusy, "연결 해제", true),
            TunnelState.Disconnecting => ("연결 해제 중...", Color.DarkOrange, _iconBusy, "연결", false),
            _ => ("연결 안 됨", Color.DimGray, _iconOff, "연결", true),
        };

        _statusLabel.Text = ui.text;
        _statusLabel.ForeColor = ui.color;
        _connectButton.Text = ui.button;
        _connectButton.Enabled = ui.enabled;
        _trayToggle.Text = ui.button;
        _trayToggle.Enabled = ui.enabled;
        _importButton.Enabled = state is TunnelState.NoConfig or TunnelState.Disconnected;
        _tray.Icon = ui.icon;
        _tray.Text = "HAIN VPN - " + ui.text;
        Icon = ui.icon;

        if (notify)
            _tray.ShowBalloonTip(1500, "HAIN VPN", ui.text, ToolTipIcon.None);
    }

    /// <summary>연결 중이면 1초마다 터널 어댑터의 송수신량을 측정해 그래프에 추가합니다.</summary>
    private void UpdateTraffic()
    {
        if (_lastState != TunnelState.Connected)
        {
            if (_graph.HasData) _graph.Clear();
            _traffic.Reset();
            _speedLabel.ForeColor = Color.Gray;
            _speedLabel.Text = "▼ 받기  -\n▲ 보내기  -";
            return;
        }

        if (_traffic.Sample() is not { } rate)
        {
            _speedLabel.Text = "터널 어댑터를 찾는 중...";
            return;
        }
        var (down, up) = rate;

        _graph.Push(down, up);
        _speedLabel.ForeColor = Color.Black;
        _speedLabel.Text =
            $"▼ 받기  {TrafficMonitor.FormatRate(down),-10}  (누적 {TrafficMonitor.FormatBytes(_traffic.TotalRx)})\n" +
            $"▲ 보내기  {TrafficMonitor.FormatRate(up),-10}  (누적 {TrafficMonitor.FormatBytes(_traffic.TotalTx)})";
        _tray.Text = Truncate($"HAIN VPN 연결됨\n▼ {TrafficMonitor.FormatRate(down)}  ▲ {TrafficMonitor.FormatRate(up)}");
    }

    // NotifyIcon.Text 는 127자 제한
    private static string Truncate(string s) => s.Length <= 127 ? s : s[..127];

    /// <summary>상태 색상의 원형 아이콘을 그려서 만듭니다 (별도 리소스 파일 불필요).</summary>
    private static Icon MakeIcon(Color color)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            using var brush = new SolidBrush(color);
            g.FillEllipse(brush, 2, 2, 28, 28);
            using var font = new Font("Segoe UI", 14f, FontStyle.Bold, GraphicsUnit.Pixel);
            using var white = new SolidBrush(Color.White);
            var size = g.MeasureString("H", font);
            g.DrawString("H", font, white, (32 - size.Width) / 2, (32 - size.Height) / 2);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }
}
