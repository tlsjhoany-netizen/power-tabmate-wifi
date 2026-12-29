using System.Drawing;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;
using QRCoder;

namespace PowerTabmateReceiver;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new ReceiverForm());
    }
}

internal sealed class ReceiverForm : Form
{
    private const int Port = 8765;
    private readonly Label status = new() { AutoSize = true, ForeColor = Color.LightGreen, Text = "Esperando conexión…" };
    private readonly ComboBox addresses = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 280 };
    private readonly PictureBox qr = new() { Width = 230, Height = 230, SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.White };
    private readonly Button startButton = new() { Text = "INICIAR RECEPTOR", AutoSize = true };
    private readonly Button hideButton = new() { Text = "MINIMIZAR Y USAR CLIP STUDIO", AutoSize = true, Enabled = false };
    private readonly NotifyIcon tray = new() { Text = "Power Tabmate PC", Icon = SystemIcons.Application, Visible = true, ContextMenuStrip = new ContextMenuStrip() };
    private readonly string token = Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(16));
    private TcpListener? listener;
    private CancellationTokenSource? cancellation;

    public ReceiverForm()
    {
        Text = "Power Tabmate PC";
        BackColor = Color.FromArgb(24, 25, 34);
        ForeColor = Color.White;
        Width = 430; Height = 520;
        StartPosition = FormStartPosition.CenterScreen;
        var heading = new Label { Text = "POWER TABMATE", Font = new Font("Segoe UI", 19, FontStyle.Bold), AutoSize = true, ForeColor = Color.White, Left = 24, Top = 18 };
        var subtitle = new Label { Text = "Conecta tu Android escaneando este QR", AutoSize = true, Left = 26, Top = 58, ForeColor = Color.Gainsboro };
        addresses.Left = 26; addresses.Top = 92;
        qr.Left = 85; qr.Top = 132;
        status.Left = 26; status.Top = 375;
        startButton.Left = 26; startButton.Top = 410;
        hideButton.Left = 26; hideButton.Top = 452;
        Controls.AddRange([heading, subtitle, addresses, qr, status, startButton, hideButton]);
        Load += (_, _) => RefreshAddresses();
        addresses.SelectedIndexChanged += (_, _) => UpdateQr();
        startButton.Click += async (_, _) => await StartReceiver();
        hideButton.Click += (_, _) => { Hide(); WindowState = FormWindowState.Minimized; };
        tray.ContextMenuStrip!.Items.Add("Abrir Power Tabmate", null, (_, _) => { Show(); WindowState = FormWindowState.Normal; Activate(); });
        tray.ContextMenuStrip.Items.Add("Salir", null, (_, _) => { tray.Visible = false; cancellation?.Cancel(); listener?.Stop(); Application.Exit(); });
        tray.DoubleClick += (_, _) => { Show(); WindowState = FormWindowState.Normal; Activate(); };
        FormClosing += (_, e) => { if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); } };
    }

    private void RefreshAddresses()
    {
        addresses.Items.Clear();
        foreach (var ip in NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up)
            .SelectMany(n => n.GetIPProperties().UnicastAddresses)
            .Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a.Address))
            .Select(a => a.Address.ToString()).Distinct()) addresses.Items.Add(ip);
        if (addresses.Items.Count > 0) addresses.SelectedIndex = 0;
        else status.Text = "No se encontró una dirección Wi-Fi activa.";
    }

    private void UpdateQr()
    {
        if (addresses.SelectedItem is not string ip) return;
        var payload = $"PTM1|{ip}|{Port}|{token}";
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.Q);
        var code = new PngByteQRCode(data);
        using var ms = new MemoryStream(code.GetGraphic(8));
        using var source = Image.FromStream(ms);
        qr.Image?.Dispose();
        qr.Image = new Bitmap(source);
    }

    private async Task StartReceiver()
    {
        if (listener != null) return;
        try
        {
            cancellation = new CancellationTokenSource();
            listener = new TcpListener(IPAddress.Any, Port);
            listener.Start();
            startButton.Enabled = false;
            hideButton.Enabled = true;
            status.Text = $"Activo en {addresses.SelectedItem}:{Port}. Escanea el QR.";
            _ = Task.Run(() => ListenLoop(cancellation.Token));
        }
        catch (Exception ex) { status.Text = "Error: " + ex.Message; }
        await Task.CompletedTask;
    }

    private async Task ListenLoop(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && listener != null)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(ct); }
            catch { break; }
            _ = Task.Run(() => HandleClient(client, ct), ct);
        }
    }

    private sealed class ClientGestureState
    {
        public bool RotationHeld;
        public bool SpaceHeld;
    }

    private async Task HandleClient(TcpClient client, CancellationToken ct)
    {
        var gestureState = new ClientGestureState();
        try
        {
            client.NoDelay = true;
            client.ReceiveBufferSize = 4096;
            client.SendBufferSize = 4096;
            using (client)
            using (var stream = client.GetStream())
            using (var reader = new StreamReader(stream, Encoding.UTF8, true, 1024, true))
            using (var writer = new StreamWriter(stream, new UTF8Encoding(false), 1024, true) { AutoFlush = true })
            {
                var auth = await reader.ReadLineAsync(ct);
                if (auth != "AUTH|" + token) { await writer.WriteLineAsync("DENIED"); return; }
                await writer.WriteLineAsync("OK");
                SetStatus("Android conectado. Abre Clip Studio y usa el mando.");
                string? line;
                while (!ct.IsCancellationRequested && (line = await reader.ReadLineAsync(ct)) != null)
                {
                    var command = line.Trim();
                    if (command.Length == 0 || command.Length > 100) continue;
                    try
                    {
                        BeginInvoke(new Action(() => ProcessCommand(command, gestureState)));
                    }
                    catch (InvalidOperationException) { break; }
                }
            }
        }
        catch (IOException) { }
        catch (SocketException) { }
        catch (OperationCanceledException) { }
        finally
        {
            // Si el móvil se desconecta mientras mantiene un gesto, liberar siempre las teclas.
            try
            {
                if (!IsDisposed && IsHandleCreated)
                    BeginInvoke(new Action(() => ReleaseHeldInputs(gestureState.RotationHeld, gestureState.SpaceHeld)));
            }
            catch { }
            SetStatus("Android desconectado. Esperando conexión…");
        }
    }

    private void ProcessCommand(string command, ClientGestureState state)
    {
        if (command == "TAB") { SendKeys.SendWait("{TAB}"); return; }
        if (command == "SHIFT_TAB") { SendKeys.SendWait("+{TAB}"); return; }
        if (command == "UNDO") { SendKeys.SendWait("^z"); return; }
        if (command == "REDO") { SendKeys.SendWait("^y"); return; }
        if (command == "ZOOM_IN") { MouseWheel(120); return; }
        if (command == "ZOOM_OUT") { MouseWheel(-120); return; }
        if (command.StartsWith("WHEEL|", StringComparison.Ordinal))
        {
            if (int.TryParse(command.AsSpan(6), out var delta)) MouseWheel(Math.Clamp(delta, -1200, 1200));
            return;
        }
        if (command == "ROTATE_START")
        {
            if (!state.RotationHeld) { KeyDown(0x52); MouseButtonDown(0x0008); state.RotationHeld = true; }
            return;
        }
        if (command.StartsWith("ROTATE_MOVE|", StringComparison.Ordinal))
        {
            var parts = command.Split('|');
            if (parts.Length == 3 && int.TryParse(parts[1], out var dx) && int.TryParse(parts[2], out var dy) && state.RotationHeld)
                MouseMove(Math.Clamp(dx * 2, -1000, 1000), Math.Clamp(dy * 2, -1000, 1000));
            return;
        }
        if (command == "ROTATE_END")
        {
            if (state.RotationHeld) { MouseButtonUp(0x0010); KeyUp(0x52); state.RotationHeld = false; }
            return;
        }
        if (command == "SPACE_DOWN") { if (!state.SpaceHeld) { KeyDown(0x20); state.SpaceHeld = true; } return; }
        if (command == "SPACE_UP") { if (state.SpaceHeld) { KeyUp(0x20); state.SpaceHeld = false; } return; }
        if (command == "BRUSH_SIZE_UP") { BrushSizeClick(); return; }
    }

    private static void ReleaseHeldInputs(bool rotationHeld, bool spaceHeld)
    {
        if (rotationHeld) { MouseButtonUp(0x0010); KeyUp(0x52); }
        if (spaceHeld) KeyUp(0x20);
    }

    private void SetStatus(string message)
    {
        if (IsDisposed || !IsHandleCreated) return;
        try
        {
            if (InvokeRequired) BeginInvoke(new Action(() => status.Text = message));
            else status.Text = message;
        }
        catch { }
    }

    private static void BrushSizeClick()
    {
        KeyDown(0x11); // Ctrl
        KeyDown(0x10); // Shift
        MouseButtonDown(0x0002); // left button
        MouseButtonUp(0x0004);
        KeyUp(0x10);
        KeyUp(0x11);
    }

    private static void MouseWheel(int delta) => SendMouse(0, 0, unchecked((uint)delta), 0x0800);
    private static void MouseMove(int dx, int dy) => SendMouse(dx, dy, 0, 0x0001);
    private static void MouseButtonDown(uint flag) => SendMouse(0, 0, 0, flag);
    private static void MouseButtonUp(uint flag) => SendMouse(0, 0, 0, flag);
    private static void KeyDown(ushort vk) => SendKeyboard(vk, 0);
    private static void KeyUp(ushort vk) => SendKeyboard(vk, 0x0002);

    private static void SendMouse(int dx, int dy, uint data, uint flags)
    {
        var input = new INPUT { type = 0, U = new INPUTUNION { mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = data, dwFlags = flags } } };
        SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    private static void SendKeyboard(ushort vk, uint flags)
    {
        var input = new INPUT { type = 1, U = new INPUTUNION { ki = new KEYBDINPUT { wVk = vk, dwFlags = flags } } };
        SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT { public uint type; public INPUTUNION U; }
    [StructLayout(LayoutKind.Explicit)]
    private struct INPUTUNION
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
    }
    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx, dy;
        public uint mouseData, dwFlags, time;
        public UIntPtr dwExtraInfo;
    }
    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk, wScan;
        public uint dwFlags, time;
        public UIntPtr dwExtraInfo;
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            cancellation?.Cancel(); listener?.Stop(); tray.Visible = false; tray.Dispose(); qr.Image?.Dispose();
        }
        base.Dispose(disposing);
    }
}
