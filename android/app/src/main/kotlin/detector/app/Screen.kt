package detector.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import detector.Device
import detector.LEVELS_KEPT
import detector.Station
import detector.clock
import kotlinx.coroutines.delay

val BACKGROUND = Color(0xff0e1113)
val CARD = Color(0xff181c1f)
val LINE = Color(0xff4d5761)
val TEXT = Color(0xffe8ebee)
val DIM = Color(0xffaab3bc)
val ACCENT = Color(0xffef4444)
val CORNERS = RoundedCornerShape(14.dp)

const val REFRESH_MILLIS = 500L
const val QUIETEST = -100
const val LOUDEST = -20

@Composable
fun Screen(sources: List<Source>) {
  var tab by remember { mutableIntStateOf(0) }
  var opened by remember { mutableStateOf("") }
  var devices by remember { mutableStateOf(emptyList<Device>()) }
  var groups by remember { mutableStateOf(emptyList<String>()) }
  var status by remember { mutableStateOf("") }
  var locked by remember(tab) { mutableStateOf(sources[tab].lockedTo) }
  var playing by remember(tab) { mutableStateOf(sources[tab].playing) }
  var now by remember { mutableLongStateOf(clock()) }
  val source = sources[tab]
  val found = devices.groupBy { it.group }
  val (busy, quiet) = groups.partition { it in found || it == locked }

  LaunchedEffect(tab) {
    while (true) {
      devices = source.devices.all()
      groups = source.groups
      status = source.status
      now = clock()
      delay(REFRESH_MILLIS)
    }
  }

  Column(Modifier.fillMaxSize().background(BACKGROUND).safeDrawingPadding().padding(horizontal = 12.dp)) {
    Words("Device Detector", 32.sp, weight = FontWeight.ExtraBold, modifier = Modifier.padding(6.dp, 12.dp, 6.dp, 0.dp))
    Words(status, 15.sp, DIM, Modifier.padding(6.dp, 0.dp, 6.dp, 12.dp))
    Tabs(sources.map { it.name }, tab) { tab = it }
    LazyColumn(Modifier.fillMaxSize().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      items(busy + quiet, { it }) { group ->
        Group(group, found[group].orEmpty(), group == locked, opened, playing, now,
          onLock = {
            locked = if (locked == group) "" else group
            source.lockedTo = locked
          },
          onPlay = { station ->
            playing = if (playing == station) null else station
            source.playing = playing
          },
          onOpen = { key -> opened = if (opened == key) "" else key })
      }
    }
  }
}

@Composable
fun Tabs(names: List<String>, selected: Int, onSelect: (Int) -> Unit) {
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    for (n in names.indices) {
      val color = if (n == selected) ACCENT else BACKGROUND
      val edge = if (n == selected) ACCENT else LINE
      Box(Modifier.weight(1f).clip(CORNERS).background(color).border(2.dp, edge, CORNERS).clickable { onSelect(n) }
        .padding(12.dp), Alignment.Center) { Words(names[n], 17.sp) }
    }
  }
}

@Composable
fun Group(name: String, devices: List<Device>, locked: Boolean, opened: String, playing: Station?, now: Long,
  onLock: () -> Unit, onPlay: (Station) -> Unit, onOpen: (String) -> Unit) {
  val color = if (devices.isEmpty()) DIM else TEXT
  val height = if (devices.isEmpty()) 8.dp else 14.dp
  Column(Modifier.fillMaxWidth().clip(CORNERS).background(CARD).border(2.dp, if (locked) ACCENT else LINE, CORNERS)) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onLock).padding(16.dp, height), verticalAlignment = Alignment.CenterVertically) {
      Words(name, 20.sp, color, Modifier.weight(1f))
      if (locked) Words("LOCKED", 13.sp, ACCENT, Modifier.padding(end = 12.dp))
      Words(devices.size.toString(), 20.sp, color)
    }
    for (device in devices.sortedByDescending { it.best }) {
      val isOpen = opened == name + device.key
      Box(Modifier.fillMaxWidth().height(2.dp).background(LINE))
      DeviceRow(device, isOpen, playing, if (isOpen) now else 0, onPlay) { onOpen(name + device.key) }
    }
  }
}

@Composable
fun DeviceRow(device: Device, open: Boolean, playing: Station?, now: Long, onPlay: (Station) -> Unit, onClick: () -> Unit) {
  Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Words(device.name, 18.sp)
        Words(device.where, 14.sp, DIM)
      }
      Words("${device.level} dB", 18.sp)
    }
    LevelBar(device.level)
    if (!open) return@Column
    History(device.levels)
    device.station?.let { PlayButton(it == playing) { onPlay(it) } }
    for ((label, value) in device.facts) Fact(label, value)
    Fact("Best", "${device.best} dB")
    Fact("Worst", "${device.worst} dB")
    Fact("Heard", "${device.times} times")
    Fact("First", ago(now - device.firstHeard))
    Fact("Last", ago(now - device.lastHeard))
  }
}

@Composable
fun LevelBar(level: Int) {
  Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).clip(CORNERS).background(BACKGROUND)) {
    Box(Modifier.fillMaxWidth(shareOf(level)).fillMaxHeight().background(ACCENT))
  }
}

@Composable
fun History(levels: List<Int>) {
  Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(64.dp), Arrangement.spacedBy(3.dp), Alignment.Bottom) {
    for (n in 0 until LEVELS_KEPT) {
      val level = levels.getOrNull(n - LEVELS_KEPT + levels.size)
      val color = if (level == null) LINE else ACCENT
      Box(Modifier.weight(1f).fillMaxHeight(shareOf(level ?: QUIETEST)).background(color))
    }
  }
}

@Composable
fun PlayButton(isPlaying: Boolean, onClick: () -> Unit) {
  val color = if (isPlaying) ACCENT else CARD
  val edge = if (isPlaying) ACCENT else LINE
  Box(Modifier.padding(top = 14.dp).fillMaxWidth().clip(CORNERS).background(color).border(2.dp, edge, CORNERS)
    .clickable(onClick = onClick).padding(12.dp), Alignment.Center) { Words(if (isPlaying) "Stop" else "Listen", 17.sp) }
}

@Composable
fun Fact(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(16.dp)) {
    Words(label, 15.sp, DIM)
    Words(value, 15.sp, modifier = Modifier.weight(1f), align = TextAlign.End)
  }
}

@Composable
fun Words(text: String, size: TextUnit, color: Color = TEXT, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.SemiBold,
  align: TextAlign = TextAlign.Start) {
  Text(text, modifier, color, fontSize = size, fontWeight = weight, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

fun shareOf(level: Int): Float {
  return ((level - QUIETEST).toFloat() / (LOUDEST - QUIETEST)).coerceIn(0.03f, 1f)
}

fun ago(millis: Long): String {
  val seconds = millis / 1000
  if (seconds < 60) return "${seconds}s ago"
  return "${seconds / 60}m ${seconds % 60}s ago"
}
