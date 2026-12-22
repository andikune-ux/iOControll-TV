package io.konnecttv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.andikuneiocontroll.TabBarClearance
import io.konnecttv.TvViewModel
import io.konnecttv.data.SavedTv
import java.util.Locale

private val SleepChoices = listOf(5, 15, 30, 60)
private val Mint = Color(0xFF3FD6A0)
private val Cyan = Color(0xFF9FF7FF)

@Composable
fun BoostScreen(vm: TvViewModel, tv: SavedTv) {
    val mem by vm.memory.collectAsStateWithLifecycle()
    val tweaks by vm.tweaks.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var pickSleep by remember { mutableStateOf(false) }
    var showLaunchers by remember { mutableStateOf(false) }
    val launchers by vm.launchers.collectAsStateWithLifecycle()
    val icons by vm.icons.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Boost", style = H1, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val m = mem
                StatCard("RAM", m?.freeKb, m?.totalKb, Modifier.weight(1f))
                StatCard("Penyimpanan", m?.storageFreeKb, m?.storageTotalKb, Modifier.weight(1f))
            }
            tv.ramBefore?.let { Text("RAM bebas sebelum optimasi: ${gb(it)}", style = Small, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }

            Card {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Ganti Launcher Utama", style = Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                    Spacer(Modifier.height(5.dp))
                    Text("Pilih aplikasi yang sudah terpasang dan mendukung kategori HOME.", style = Small)
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(if (busy) "Memindai…" else "Pilih Launcher") {
                        showLaunchers = true
                        vm.refreshLaunchers()
                    }
                }
            }

            val t = tweaks
            TweakRow("Matikan animasi", "Menu & jendela terbuka instan tanpa jeda", t?.animationsOff == true) { vm.setAnimationsOff(it) }
            TweakRow("Matikan screensaver", "Menghemat daya & sistem saat TV diam", t?.screensaverOff == true) { vm.setScreensaverOff(it) }
            Card(onClick = { pickSleep = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Waktu tidur otomatis", style = Body)
                        Text("TV mati otomatis saat tidak digunakan", style = Small)
                    }
                    // Android stores "never" as Integer.MAX_VALUE ms, about 35791 minutes.
                    val sleep = t?.sleepMinutes?.let { if (it > 24 * 60) "Jangan pernah" else "$it mnt" }
                    Text(sleep?.let { "$it ›" } ?: "›", style = Body.copy(color = C.Accent))
                }
            }
            Spacer(Modifier.height(4.dp))
            SecondaryButton(if (busy) "Memproses…" else "Tutup aplikasi latar & bersihkan cache") { vm.killBackground() }
            Spacer(Modifier.height(TabBarClearance))
        }

        GlassSheet(pickSleep, onDismiss = { pickSleep = false }) {
            Text("Waktu tidur otomatis", style = Body.copy(fontSize = 17.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SleepChoices.forEach { m -> Chip("$m menit", tweaks?.sleepMinutes == m) { vm.setSleep(m); pickSleep = false } }
            }
        }

        GlassSheet(showLaunchers, onDismiss = { showLaunchers = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Aplikasi Kandidat Launcher", style = Body.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                SecondaryButton("Pindai ulang") { vm.refreshLaunchers() }
            }
            Text("Hanya aplikasi terpasang yang mendaftarkan aktivitas MAIN + HOME yang ditampilkan.", style = Small)
            Spacer(Modifier.height(8.dp))
            if (busy && launchers.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp)
                }
            } else if (launchers.isEmpty()) {
                Text("Tidak ada aplikasi kandidat launcher yang ditemukan.", style = Small.copy(color = C.Muted))
            } else {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    launchers.forEach { launcher ->
                        Card(onClick = { vm.setDefaultLauncher(launcher); showLaunchers = false }) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val icon = icons[launcher.pkg]
                                if (icon != null) {
                                    Image(icon, contentDescription = null, modifier = Modifier.size(42.dp), contentScale = ContentScale.Fit)
                                } else {
                                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Text("TV", style = Body.copy(color = C.Accent, fontWeight = FontWeight.Bold)) }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(launcher.label, style = Body.copy(fontWeight = FontWeight.SemiBold))
                                    Text(launcher.pkg, style = Small, maxLines = 1)
                                }
                                if (launcher.isDefault) Text("AKTIF", style = Small.copy(color = C.Accent, fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun StatCard(title: String, freeKb: Long?, totalKb: Long?, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = Section)
            Spacer(Modifier.height(10.dp))
            if (freeKb == null || totalKb == null || totalKb == 0L) {
                Box(Modifier.size(110.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp) }
            } else {
                Ring(freeKb, totalKb, 110.dp)
            }
            Spacer(Modifier.height(8.dp))
            Text(if (totalKb != null && totalKb > 0) "${gb(totalKb)} total" else " ", style = Small)
        }
    }
}

@Composable
private fun Ring(freeKb: Long, totalKb: Long, size: Dp) {
    val fraction by animateFloatAsState(freeKb.toFloat() / totalKb, label = "ring")
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = 9.dp.toPx()
            val inset = w / 2
            val arc = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
            val tl = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(C.Border, 0f, 360f, false, tl, arc, style = Stroke(w))
            drawArc(C.Accent, -90f, 360f * fraction, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(gb(freeKb), style = Body.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold))
            Text("free", style = Small)
        }
    }
}

@Composable
private fun TweakRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Card(onClick = { onChange(!on) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Body)
                Text(sub, style = Small)
            }
            Spacer(Modifier.width(12.dp))
            Toggle(on, onChange)
        }
    }
}

private fun gb(kb: Long) = String.format(Locale.US, "%.1f GB", kb / 1024.0 / 1024.0)
