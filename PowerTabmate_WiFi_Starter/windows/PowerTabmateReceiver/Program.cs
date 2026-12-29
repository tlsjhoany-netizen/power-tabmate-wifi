using System.Drawing;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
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

    private async Task HandleClient(TcpClient client, CancellationToken ct)
    {
        try
        {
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
                if (AllowedCommands.Contains(line))
                {
                    var command = line;
                    try
                    {
                        BeginInvoke(new Action(() =>
                        {
                            // Never allow a shortcut error to crash the receiver and drop Wi-Fi.
                            try
                            {
                                SendShortcut(command);
                                Log($"Comando recibido: {command}");
                            }
                            catch (Exception ex)
                            {
                                Log($"Error al ejecutar {command}: {ex}");
                                SetStatus($"Error con {command}: {ex.Message}");
                            }
                        }));
                    }
                    catch (Exception ex)
                    {
                        Log($"Error al programar {command}: {ex}");
                        SetStatus("Error al procesar comando: " + ex.Message);
                    }
                }
                else
                {
                    Log("Comando ignorado: " + line);
                }
            }
            Log("Conexión Android cerrada.");
            SetStatus("Android desconectado. Esperando conexión…");
        }
        }
        catch (Exception ex)
        {
            Log("Error de conexión: " + ex);
            SetStatus("Error de conexión: " + ex.Message);
        }
    }

    private static void Log(string message)
    {
        try
        {
            var folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PowerTabmate");
            Directory.CreateDirectory(folder);
            File.AppendAllText(Path.Combine(folder, "receiver.log"), $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {message}{Environment.NewLine}");
        }
        catch { /* Logging must never interrupt the receiver. */ }
    }

    private static readonly HashSet<string> AllowedCommands = ["UNDO", "REDO", "BRUSH", "ERASER", "EYEDROPPER", "HAND", "ZOOM_IN", "ZOOM_OUT", "ROTATE", "TAB", "SHIFT_TAB"];

    private static void SendShortcut(string command)
    {
        string keys = command switch
        {
            "UNDO" => "^z", "REDO" => "^y", "BRUSH" => "b", "ERASER" => "e",
            "EYEDROPPER" => "i", "HAND" => " ", "ZOOM_IN" => "^{+}",
            "ZOOM_OUT" => "^-", "ROTATE" => "r", "TAB" => "{TAB}",
            "SHIFT_TAB" => "+{TAB}", _ => ""
        };
        if (keys.Length > 0) SendKeys.SendWait(keys);
    }

    private void SetStatus(string message)
    {
        if (IsDisposed) return;
        if (InvokeRequired) BeginInvoke(new Action(() => status.Text = message));
        else status.Text = message;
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
