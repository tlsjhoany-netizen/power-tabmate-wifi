package com.powertabmate

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Wifi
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
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

private val Purple = Color(0xFF8B68E8)
private val Dark = Color(0xFF15141C)
private val Panel = Color(0xFF24212F)
private val Muted = Color(0xFFBDB5D0)

class MainActivity : ComponentActivity() {
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: OutputStreamWriter? = null
    @Volatile private var statusCallback: ((String) -> Unit)? = null
    private val networkExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "PowerTabmate-network").apply { isDaemon = true } }
    private val sendLock = Any()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PowerTabmateScreen(
                scan = { callback ->
                    statusCallback = callback
                    IntentIntegrator(this).apply {
                        setPrompt("Escanea el QR de Power Tabmate PC")
                        setBeepEnabled(false)
                        setOrientationLocked(false)
                    }.initiateScan()
                },
                send = ::sendCommand,
                disconnect = { networkExecutor.execute { closeConnection(); runOnUiThread { statusCallback?.invoke("Desconectado") } } }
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
            } else {
                val port = parts[2].toIntOrNull()
                if (port == null || port !in 1..65535) statusCallback?.invoke("Puerto del QR no válido.")
                else connect(parts[1], port, parts[3])
            }
        }
    }

    private fun connect(host: String, port: Int, token: String) {
        statusCallback?.invoke("Conectando a $host…")
        networkExecutor.execute {
            closeConnection()
            var candidate: Socket? = null
            try {
                val connectedSocket = Socket().apply {
                    tcpNoDelay = true
                    keepAlive = true
                    connect(InetSocketAddress(host, port), 7000)
                    soTimeout = 7000
                }
                candidate = connectedSocket
                val out = OutputStreamWriter(connectedSocket.getOutputStream(), Charsets.UTF_8)
                val input = BufferedReader(InputStreamReader(connectedSocket.getInputStream(), Charsets.UTF_8))
                out.write("AUTH|$token\n")
                out.flush()
                if (input.readLine() != "OK") throw IllegalStateException("El PC rechazó la conexión")
                connectedSocket.soTimeout = 0
                synchronized(sendLock) { socket = connectedSocket; writer = out }
                runOnUiThread { statusCallback?.invoke("Conectado a Power Tabmate PC") }
            } catch (e: Exception) {
                try { candidate?.close() } catch (_: Exception) {}
                closeConnection()
                runOnUiThread { statusCallback?.invoke("No se pudo conectar. Revisa que ambos estén en la misma Wi-Fi y permite Power Tabmate en el firewall de Windows.") }
            }
        }
    }

    // Un solo hilo serializa TODOS los envíos. Así no se mezclan líneas TCP
    // cuando se arrastran las ruedas o se mantienen teclas pulsadas.
    private fun sendCommand(command: String) {
        networkExecutor.execute {
            try {
                synchronized(sendLock) {
                    val activeSocket = socket ?: throw IllegalStateException("Sin conexión")
                    if (!activeSocket.isConnected || activeSocket.isClosed) throw IllegalStateException("Socket cerrado")
                    val activeWriter = writer ?: throw IllegalStateException("Sin conexión")
                    activeWriter.write(command)
                    activeWriter.write("\n")
                    activeWriter.flush()
                }
            } catch (e: Exception) {
                closeConnection()
                runOnUiThread { statusCallback?.invoke("Conexión interrumpida. Vuelve a escanear el QR para reconectar.") }
            }
        }
    }

    private fun closeConnection() {
        synchronized(sendLock) {
            try { writer?.close() } catch (_: Exception) {}
            try { socket?.close() } catch (_: Exception) {}
            writer = null
            socket = null
        }
    }

    override fun onDestroy() {
        closeConnection()
        networkExecutor.shutdownNow()
        super.onDestroy()
    }
}

@Composable
private fun PowerTabmateScreen(scan: ((String) -> Unit) -> Unit, send: (String) -> Unit, disconnect: () -> Unit) {
    var status by remember { mutableStateOf("Sin conexión") }
    MaterialTheme(colorScheme = darkColorScheme(primary = Purple, background = Dark, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF090511)).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF130923), RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("POWER", color = Color(0xFFB14CFF), fontSize = 23.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Black)
                        Spacer(Modifier.width(5.dp)); Text("TABMATE", color = Color.White, fontSize = 23.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Black)
                    }
                    Text("CONTROL PARA CLIP STUDIO PAINT", color = Muted, fontSize = 8.sp, letterSpacing = 1.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(status, color = if (status.startsWith("Conectado")) Color(0xFF70D69A) else Muted, fontSize = 9.sp)
                    Row {
                        TextButton(onClick = { scan { status = it } }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) { Text("CONECTAR", color = Color(0xFFCB8BFF), fontSize = 9.sp) }
                        TextButton(onClick = disconnect, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) { Text("SALIR", color = Muted, fontSize = 9.sp) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeonKey("▣", "TAB", Modifier.weight(1f)) { send("TAB") }
                NeonKey("←", "SHIFT + TAB", Modifier.weight(1f)) { send("SHIFT_TAB") }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.05f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    RotationWheel(Modifier.fillMaxWidth().aspectRatio(1f), send)
                    Spacer(Modifier.height(8.dp))
                    Text("ROTACIÓN", color = Color.White, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text("R + CLIC DERECHO", color = Color(0xFFBD8BFF), fontSize = 10.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            SmallActionKey("↶", "UNDO") { send("UNDO") }
                            SmallActionKey("↷", "REDO") { send("REDO") }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(70.dp).background(Color(0xFF160B28), CircleShape).border(2.dp, Purple, CircleShape)
                                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); send("ZOOM_IN"); while (true) { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) break } } }, contentAlignment = Alignment.Center) {
                                Text("+", color = Color.White, fontSize = 42.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Light)
                            }
                            Text("ACERCAR", color = Muted, fontSize = 8.sp)
                        }
                    }
                }
                Column(Modifier.weight(0.82f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("ZOOM", color = Color(0xFFCE8BFF), fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 2.sp)
                    Spacer(Modifier.height(8.dp)); VerticalZoomWheel(Modifier.fillMaxHeight(0.92f).fillMaxWidth(), send)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().height(112.dp).background(Color(0xFF10091D), RoundedCornerShape(24.dp)).border(1.5.dp, Purple.copy(alpha = 0.85f), RoundedCornerShape(24.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldSpace(Modifier.weight(1f).fillMaxHeight(), send)
                Box(Modifier.width(1.dp).fillMaxHeight(0.78f).background(Purple.copy(alpha = 0.7f)))
                BrushSizeControl(Modifier.weight(1.25f).fillMaxHeight(), send)
            }
            Spacer(Modifier.height(5.dp))
            Text("Desliza la rueda para controlar el zoom · Mantén MANO para mover el lienzo", color = Color(0xFF81758F), fontSize = 8.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
private fun NeonKey(symbol: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.height(62.dp), shape = RoundedCornerShape(32.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10091D)), contentPadding = PaddingValues(8.dp)) {
        Text(symbol, color = Color.White, fontSize = 25.sp); Spacer(Modifier.width(8.dp)); Text(label, color = Color.White, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}


@Composable
private fun SmallActionKey(symbol: String, label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(width = 52.dp, height = 38.dp),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF160B28)),
        contentPadding = PaddingValues(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(symbol, color = Color.White, fontSize = 17.sp)
            Spacer(Modifier.width(2.dp))
            Text(label, color = Color.White, fontSize = 8.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

@Composable
private fun HoldSpace(modifier: Modifier, send: (String) -> Unit) {
    Box(modifier.background(Color(0xFF170D29), RoundedCornerShape(18.dp)).border(1.5.dp, Purple, RoundedCornerShape(18.dp)).pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(); send("SPACE_DOWN"); try { do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed }) } finally { send("SPACE_UP") } }
    }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("✋", color = Color.White, fontSize = 30.sp); Text("MANO", color = Color.White, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold); Text("(SPACE)", color = Color(0xFFBD8BFF), fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

@Composable
private fun BrushSizeControl(modifier: Modifier, send: (String) -> Unit) {
    Box(modifier.background(Color(0xFF170D29), RoundedCornerShape(18.dp)).border(1.dp, Purple.copy(alpha = 0.75f), RoundedCornerShape(18.dp)).pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(); send("BRUSH_SIZE_UP"); while (true) { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) break } }
    }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("／", color = Color.White, fontSize = 30.sp); Text("TAMAÑO PINCEL", color = Color.White, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold); Text("CTRL + SHIFT + CLIC", color = Color(0xFFBD8BFF), fontSize = 8.sp)
        }
    }
}

@Composable
private fun RotationWheel(modifier: Modifier, send: (String) -> Unit) {
    Box(modifier.background(Color(0xFF1A1030), CircleShape).border(3.dp, Purple, CircleShape).padding(9.dp).border(2.dp, Color(0xFF57318B), CircleShape).pointerInput(Unit) {
        detectDragGestures(onDragStart = { send("ROTATE_START") }, onDragEnd = { send("ROTATE_END") }, onDragCancel = { send("ROTATE_END") }) { change, drag -> change.consume(); send("ROTATE_MOVE|${drag.x.roundToInt()}|${drag.y.roundToInt()}") }
    }, contentAlignment = Alignment.Center) { Text("⟳", color = Color.White, fontSize = 58.sp) }
}

@Composable
private fun VerticalZoomWheel(modifier: Modifier, send: (String) -> Unit) {
    var accumulated by remember { mutableFloatStateOf(0f) }
    Box(modifier.background(Color(0xFF160B28), RoundedCornerShape(42.dp)).border(2.dp, Purple, RoundedCornerShape(42.dp)).pointerInput(Unit) {
        detectDragGestures(onDragStart = { accumulated = 0f }) { change, drag ->
            change.consume(); accumulated += drag.y; val ticks = (-accumulated / 13f).toInt()
            if (ticks != 0) { repeat(abs(ticks).coerceAtMost(8)) { send(if (ticks > 0) "WHEEL|120" else "WHEEL|-120") }; accumulated += ticks * 13f }
        }
    }, contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxHeight().padding(vertical = 15.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Text("▲", color = Color.White, fontSize = 22.sp)
            Box(Modifier.weight(1f).width(28.dp).background(Color(0xFF33204D), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) { Box(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 2.dp).background(Color(0xFF9A52F4), RoundedCornerShape(18.dp))) }
            Text("▼", color = Color.White, fontSize = 22.sp)
        }
    }
}
