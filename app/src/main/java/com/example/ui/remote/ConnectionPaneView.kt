package dev.andikuneiocontroll.ui.remote

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.andikuneiocontroll.MainViewModel
import dev.andikuneiocontroll.remote.discovery.DiscoveredTv
import dev.andikuneiocontroll.ui.remote.dialogs.AdbPairingDialog
import dev.andikuneiocontroll.ui.theme.DarkBgCard
import dev.andikuneiocontroll.ui.theme.DarkBgCardElevated
import dev.andikuneiocontroll.ui.theme.DarkBgPrimary
import dev.andikuneiocontroll.ui.theme.StabiloCyan
import dev.andikuneiocontroll.ui.theme.StabiloLime
import dev.andikuneiocontroll.ui.theme.StabiloPink
import dev.andikuneiocontroll.ui.theme.StabiloYellow
import dev.andikuneiocontroll.ui.theme.TextPrimary
import dev.andikuneiocontroll.ui.theme.TextSecondary

@Composable
fun ConnectionPaneView(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val discovered by viewModel.discoveredTvs.collectAsState()
    val saved by viewModel.savedTvs.collectAsState()
    val scanning by viewModel.isScanningTv.collectAsState()
    val connection by viewModel.remoteController.connectionState.collectAsState()

    var manualHost by remember { mutableStateOf("") }
    var manualTlsPort by remember { mutableStateOf("") }
    var pendingHost by remember { mutableStateOf("") }
    var pendingName by remember { mutableStateOf("Android TV") }
    var pendingPairPort by remember { mutableStateOf(0) }
    var showPairing by remember { mutableStateOf(false) }
    var pairingBusy by remember { mutableStateOf(false) }
    var pairingError by remember { mutableStateOf("") }
    var showRemote by remember { mutableStateOf(false) }

    fun handleConnect(tv: DiscoveredTv) {
        viewModel.connectToTv(tv) { success, message ->
            if (success) {
                showRemote = true
            } else if (message.startsWith("PAIRING_NEEDED")) {
                pendingHost = tv.ip
                pendingName = tv.displayName
                pendingPairPort = tv.pairingPort
                pairingError = ""
                showPairing = true
            } else {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().background(DarkBgPrimary).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = DarkBgCard),
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, StabiloCyan.copy(alpha = 0.45f))
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, null, tint = StabiloCyan, modifier = Modifier.size(20.dp))
                    Text("ADB WIRELESS REMOTE", color = StabiloCyan, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    if (connection.isConnected) "Terhubung: ${connection.tv?.displayName ?: "Android TV"}"
                    else "Hubungkan ke Android TV / Google TV melalui Wireless Debugging.",
                    color = if (connection.isConnected) StabiloLime else TextSecondary,
                    fontSize = 12.sp
                )
                if (connection.isConnected) {
                    Button(
                        onClick = { showRemote = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = StabiloLime)
                    ) { Text("Buka Remote", color = Color.Black, fontWeight = FontWeight.Bold) }
                }
                Button(
                    onClick = { viewModel.scanTvs() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !scanning,
                    colors = ButtonDefaults.buttonColors(containerColor = StabiloCyan)
                ) {
                    if (scanning) CircularProgressIndicator(Modifier.size(17.dp), color = Color.Black, strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, null, tint = Color.Black)
                    Text(if (scanning) "Memindai layanan ADB…" else "Pindai Android TV", color = Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 7.dp))
                }
            }
        }

        Text("TV ditemukan", color = StabiloLime, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        LazyColumn(
            modifier = Modifier.weight(1f, fill = true).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(discovered, key = { it.deviceId }) { tv ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { handleConnect(tv) },
                    colors = CardDefaults.cardColors(containerColor = DarkBgCardElevated),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StabiloLime.copy(alpha = 0.3f))
                ) {
                    Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tv, null, tint = StabiloLime)
                        Column(Modifier.weight(1f).padding(start = 9.dp)) {
                            Text(tv.displayName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                "${tv.ip} · TLS ${tv.tlsPort.takeIf { it > 0 } ?: "belum ada"} · Pair ${tv.pairingPort.takeIf { it > 0 } ?: "manual"}",
                                color = TextSecondary, fontSize = 10.sp
                            )
                        }
                        Text("PILIH", color = StabiloLime, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (discovered.isEmpty() && !scanning) {
                item { Text("Belum ada layanan ADB ditemukan. Aktifkan Wireless Debugging pada TV.", color = TextSecondary, fontSize = 11.sp) }
            }
            if (saved.isNotEmpty()) {
                item { Text("PERANGKAT TERSIMPAN", color = StabiloCyan, fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                items(saved, key = { "saved_${it.id}" }) { tv ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            viewModel.connectToSavedTv(tv) { success, message ->
                                if (success) showRemote = true
                                else if (message.startsWith("PAIRING_NEEDED")) {
                                    pendingHost = tv.ipAddress
                                    pendingName = tv.displayName
                                    pendingPairPort = 0
                                    pairingError = ""
                                    showPairing = true
                                } else Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        },
                        colors = CardDefaults.cardColors(containerColor = DarkBgCardElevated),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tv, null, tint = StabiloCyan)
                            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                                Text(tv.displayName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text("${tv.ipAddress} · port TLS ${tv.port}", color = TextSecondary, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = DarkBgCard),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Koneksi manual (port TLS)", color = StabiloYellow, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                OutlinedTextField(
                    value = manualHost,
                    onValueChange = { manualHost = it },
                    label = { Text("IP TV") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = manualTlsPort,
                    onValueChange = { manualTlsPort = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port TLS dari Wireless Debugging") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val port = manualTlsPort.toIntOrNull() ?: 0
                        if (manualHost.isBlank() || port !in 1..65535) {
                            Toast.makeText(context, "IP dan port TLS harus diisi dengan benar.", Toast.LENGTH_SHORT).show()
                        } else {
                            handleConnect(DiscoveredTv(
                                deviceId = "manual:$manualHost", name = "Android TV ($manualHost)",
                                ip = manualHost.trim(), port = port, brand = "ANDROID_TV",
                                protocol = "ADB_WIFI", tlsPort = port
                            ))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = StabiloYellow)
                ) { Text("Hubungkan via TLS", color = Color.Black, fontWeight = FontWeight.Bold) }
            }
        }
    }

    if (showPairing) {
        AdbPairingDialog(
            tvName = pendingName,
            defaultHost = pendingHost,
            defaultPort = pendingPairPort,
            isSubmitting = pairingBusy,
            errorMessage = pairingError,
            onPair = { host, port, code ->
                pairingBusy = true
                pairingError = ""
                viewModel.pairToTv(host, port, code) { success, message ->
                    pairingBusy = false
                    if (success) {
                        showPairing = false
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    } else pairingError = message
                }
            },
            onCancel = { showPairing = false; pairingBusy = false }
        )
    }

    if (showRemote && connection.isConnected) {
        RemoteTvDialog(
            remoteController = viewModel.remoteController,
            onDismiss = {
                showRemote = false
                viewModel.disconnectTv()
            }
        )
    }
}
