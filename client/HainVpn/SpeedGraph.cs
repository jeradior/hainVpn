using System.Drawing.Drawing2D;

namespace HainVpn;

/// <summary>
/// 작업 관리자 네트워크 그래프처럼 최근 60초의 다운로드/업로드 속도를 오른쪽에서 왼쪽으로 흘려 그립니다.
/// 세로축은 최근 60초 최대값에 맞춰 자동으로 늘었다 줄었다 합니다.
/// </summary>
internal sealed class SpeedGraph : Control
{
    public const int Seconds = 60;

    private readonly double[] _down = new double[Seconds];
    private readonly double[] _up = new double[Seconds];
    private int _count;           // 채워진 샘플 수
    private int _scrollOffset;    // 격자 스크롤용

    private static readonly Color Back = Color.White;
    private static readonly Color Grid = Color.FromArgb(225, 236, 245);
    private static readonly Color Border = Color.FromArgb(17, 125, 187);
    private static readonly Color DownColor = Color.FromArgb(17, 125, 187);   // 받기: 파랑 (작업 관리자 색)
    private static readonly Color UpColor = Color.FromArgb(230, 120, 20);     // 보내기: 주황

    public SpeedGraph()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer |
                 ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
    }

    public bool HasData => _count > 0;

    public double CurrentDown => _count > 0 ? _down[Seconds - 1] : 0;
    public double CurrentUp => _count > 0 ? _up[Seconds - 1] : 0;

    /// <summary>1초마다 새 값을 추가합니다 (바이트/초).</summary>
    public void Push(double downBps, double upBps)
    {
        Array.Copy(_down, 1, _down, 0, Seconds - 1);
        Array.Copy(_up, 1, _up, 0, Seconds - 1);
        _down[Seconds - 1] = downBps;
        _up[Seconds - 1] = upBps;
        if (_count < Seconds) _count++;
        _scrollOffset = (_scrollOffset + 1) % 10;
        Invalidate();
    }

    public void Clear()
    {
        Array.Clear(_down);
        Array.Clear(_up);
        _count = 0;
        Invalidate();
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.Clear(Back);

        const int labelH = 16;
        var plot = new Rectangle(0, labelH, Width - 1, Height - labelH - 1);
        if (plot.Width < 10 || plot.Height < 10) return;

        // 세로축 최대값: 최근 최대값을 보기 좋은 단위로 올림 (최소 100 Kbps)
        double peak = Math.Max(_down.Max(), _up.Max());
        double scale = NiceCeiling(Math.Max(peak * 8, 100_000)) / 8;   // 비트 단위로 깔끔하게 맞춘 뒤 바이트로

        using var font = new Font("맑은 고딕", 8f);
        using (var labelBrush = new SolidBrush(Color.DimGray))
        {
            // 범례: ■ 받기 ■ 보내기 · 최근 60초
            float x = 0;
            using (var downBrush = new SolidBrush(DownColor))
            using (var upBrush = new SolidBrush(UpColor))
            {
                foreach (var (text, brush) in new[] { ("■ 받기  ", (Brush)downBrush), ("■ 보내기  ", upBrush), ($"최근 {Seconds}초", labelBrush) })
                {
                    g.DrawString(text, font, brush, x, 1);
                    x += g.MeasureString(text, font).Width;
                }
            }
            string max = TrafficMonitor.FormatRate(scale);
            var sz = g.MeasureString(max, font);
            g.DrawString(max, font, labelBrush, Width - sz.Width, 1);
        }

        // 격자: 가로 4칸, 세로 6칸(10초 간격, 그래프와 함께 흐름)
        using (var gridPen = new Pen(Grid))
        {
            for (int i = 1; i < 4; i++)
            {
                int y = plot.Top + plot.Height * i / 4;
                g.DrawLine(gridPen, plot.Left, y, plot.Right, y);
            }
            float step = plot.Width / 6f;
            float shift = step * _scrollOffset / 10f;
            for (float x = plot.Right - shift; x > plot.Left; x -= step)
                g.DrawLine(gridPen, x, plot.Top, x, plot.Bottom);
        }

        g.SmoothingMode = SmoothingMode.AntiAlias;
        DrawSeries(g, plot, _down, scale, DownColor, fill: true);
        DrawSeries(g, plot, _up, scale, UpColor, fill: false);
        g.SmoothingMode = SmoothingMode.None;

        using (var borderPen = new Pen(Border))
            g.DrawRectangle(borderPen, plot);
    }

    private void DrawSeries(Graphics g, Rectangle plot, double[] data, double scale, Color color, bool fill)
    {
        if (_count < 2) return;
        int start = Seconds - _count;
        var pts = new PointF[_count];
        for (int i = 0; i < _count; i++)
        {
            float x = plot.Left + plot.Width * (start + i) / (float)(Seconds - 1);
            float y = plot.Bottom - (float)(data[start + i] / scale * plot.Height);
            pts[i] = new PointF(x, Math.Max(plot.Top, y));
        }

        if (fill)
        {
            using var path = new GraphicsPath();
            path.AddLine(pts[0].X, plot.Bottom, pts[0].X, pts[0].Y);
            path.AddLines(pts);
            path.AddLine(pts[^1].X, pts[^1].Y, pts[^1].X, plot.Bottom);
            path.CloseFigure();
            using var brush = new SolidBrush(Color.FromArgb(40, color));
            g.FillPath(brush, path);
        }

        using var pen = new Pen(color, 1.6f);
        g.DrawLines(pen, pts);
    }

    /// <summary>1, 2, 5 × 10^n 단위로 올림</summary>
    private static double NiceCeiling(double v)
    {
        double exp = Math.Pow(10, Math.Floor(Math.Log10(v)));
        foreach (double m in new[] { 1.0, 2.0, 5.0, 10.0 })
            if (m * exp >= v) return m * exp;
        return 10 * exp;
    }
}
