package com.powertabmate

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.integration.android.IntentIntegrator
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

private val Purple = Color(0xFF8062D6)
private val Dark = Color(0xFF171820)
private val Panel = Color(0xFF252733)

class MainActivity : ComponentActivity() {
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: OutputStreamWriter? = null
    private var statusCallback: ((String) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PowerTabmateScreen(
                scan = { callback -> statusCallback = callback; IntentIntegrator(this).apply { setPrompt("Escanea el QR de Power Tabmate PC"); setBeepEnabled(false); setOrientationLocked(false) }.initiateScan() },
                send = ::sendCommand,
                disconnect = { closeConnection(); statusCallback?.invoke("Desconectado") }
            )
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            val parts = result.contents?.split('|')
            if (parts == null || parts.size != 4 || parts[0] != "PTM1") {
                statusCallback?.invoke("QR no válido. Escanea el código de Power Tabmate PC.")
            } else connect(parts[1], parts[2].toIntOrNull() ?: 8765, parts[3])
        }
    }

    private fun connect(host: String, port: Int, token: String) {
        closeConnection()
        statusCallback?.invoke("Conectando a $host…")
        thread {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(host, port), 5000)
                val out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                val input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                out.write("AUTH|$token\n"); out.flush()
                val reply = input.readLine()
                if (reply != "OK") throw IllegalStateException("El PC rechazó la conexión")
                socket = s; writer = out
                runOnUiThread { statusCallback?.invoke("Conectado a Power Tabmate PC") }
            } catch (e: Exception) {
                closeConnection()
                runOnUiThread { statusCallback?.invoke("No se pudo conectar. Revisa la misma Wi-Fi y el firewall de Windows.") }
            }
        }
    }

    // Los comandos de red se envían en un hilo de fondo. Android no permite
    // realizar operaciones de socket desde el hilo principal de la interfaz.
    private val sendLock = Any()

    private fun sendCommand(command: String) {
        thread(name = "PowerTabmate-send") {
            try {
                synchronized(sendLock) {
                    val activeWriter = writer ?: throw IllegalStateException("No hay una conexión activa")
                    activeWriter.write("$command\n")
                    activeWriter.flush()
                }
            } catch (e: Exception) {
                closeConnection()
                runOnUiThread {
                    statusCallback?.invoke("Conexión perdida: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    @Synchronized private fun closeConnection() {
        try { writer?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        writer = null; socket = null
    }

    override fun onDestroy() { closeConnection(); super.onDestroy() }
}

@Composable
private fun PowerTabmateScreen(scan: ((String) -> Unit) -> Unit, send: (String) -> Unit, disconnect: () -> Unit) {
    var status by remember { mutableStateOf("Escanea el QR que aparece en Power Tabmate PC") }
    var dragAccum by remember { mutableFloatStateOf(0f) }
    MaterialTheme(colorScheme = darkColorScheme(primary = Purple, background = Dark, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Dark).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("POWER TABMATE", color = Color.White, fontSize = 22.sp)
                    Text("Control inalámbrico para Clip Studio", color = Color.LightGray, fontSize = 12.sp)
                }
                Icon(Icons.Default.Wifi, contentDescription = "Wi-Fi", tint = Purple)
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = { scan { status = it } }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("ESCANEAR QR Y CONECTAR")
            }
            Spacer(Modifier.height(8.dp))
            Text(status, color = if (status.startsWith("Conectado")) Color(0xFF70D69A) else Color.LightGray, fontSize = 11.sp)
            TextButton(onClick = disconnect) { Text("DESCONECTAR", color = Color.LightGray) }
            Spacer(Modifier.height(8.dp))
            Text("ATAJOS", color = Color.LightGray, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            val rows = listOf(
                listOf("DESHACER" to "UNDO", "REHACER" to "REDO", "PINCEL" to "BRUSH"),
                listOf("BORRADOR" to "ERASER", "CUENTAGOTAS" to "EYEDROPPER", "MANO" to "HAND"),
                listOf("ZOOM +" to "ZOOM_IN", "ROTAR" to "ROTATE", "ZOOM −" to "ZOOM_OUT")
            )
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    row.forEach { (label, command) ->
                        Button(onClick = { send(command) }, modifier = Modifier.weight(1f).height(58.dp), shape = RoundedCornerShape(13.dp), colors = ButtonDefaults.buttonColors(containerColor = Panel)) {
                            Text(label, color = Color.White, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
            }
            Card(Modifier.fillMaxWidth().height(142.dp), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Purple)) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    detectDragGestures(onDragStart = { dragAccum = 0f }, onDrag = { change, amount ->
                        change.consume(); dragAccum += amount.y
                        if (dragAccum <= -22f) { send("ZOOM_IN"); dragAccum = 0f }
                        else if (dragAccum >= 22f) { send("ZOOM_OUT"); dragAccum = 0f }
                    })
                }, contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.ZoomIn, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                        Text("PANEL TÁCTIL DE ZOOM", color = Color.White, fontSize = 15.sp)
                        Text("Desliza ↑ para acercar · ↓ para alejar", color = Color.White, fontSize = 10.sp)
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            Button(onClick = { send("TAB") }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("TAB · MOSTRAR / OCULTAR INTERFAZ") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { send("SHIFT_TAB") }, modifier = Modifier.fillMaxWidth().height(46.dp)) { Text("SHIFT + TAB · ALTERNAR BARRAS") }
            Spacer(Modifier.weight(1f))
            Text("Ambos dispositivos deben estar en la misma red Wi-Fi.", color = Color.Gray, fontSize = 10.sp)
        }
    }
}
