package nl.valdetect

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

const val REFRESH_MILLIS = 500L
const val QUIETEST = -100  // At the bottom of the graph
const val LOUDEST = -20
const val BARS = 4
const val BAR_STEP = 10    // Each bar is this much louder than the one before, and the first starts as far above the next number
const val NO_BARS = -90

// These mean the same on every phone, so they are the only colours that do not come from the wallpaper.
private val COLOURS = mapOf(Tone.SAFE to Color(0xff2e7d32), Tone.COMPANY to Color(0xff1565c0), Tone.WEAK to Color(0xffffb300),
  Tone.SIDE_DOOR to Color(0xffef6c00), Tone.ALERT to Color(0xffc62828))

// Holds the radios, so that they and what they found outlive the screen.
class App : Application() {
  private val makers = Makers(this)
  val sources by lazy {
    listOf(DongleSource(this, "SDR", R.drawable.radio, SDR), CellularSource(this),
      WifiSource(this, makers), BluetoothSource(this, makers), NfcSource(this))
  }
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setRecentsScreenshotEnabled(false)  // What was found stays out of the list of open apps
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val sources = (application as App).sources
    requestPermissions(sources.flatMap { it.permissions }.distinct().toTypedArray(), 0)
    setContent { Screen(sources) }
  }
}

@Composable
fun Screen(sources: List<Source>) {
  var tab by rememberSaveable { mutableIntStateOf(0) }
  val source = sources[tab]
  val context = LocalContext.current
  val activity = LocalActivity.current ?: return

  LifecycleStartEffect(source) {
    source.start(activity)
    onStopOrDispose { source.stop() }
  }

  MaterialExpressiveTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) {
    Scaffold(bottomBar = {
      ShortNavigationBar {
        for ((n, it) in sources.withIndex()) {
          ShortNavigationBarItem(n == tab, { tab = n }, { Icon(painterResource(it.icon), null) }, { Text(it.name) })
        }
      }
    }) { edges -> key(tab) { DeviceList(source, edges) } }
  }
}

// Something in the list, drawn in the shape that fits its place.
private class Entry(val key: String, val tap: () -> Unit = {}, val draw: @Composable (ListItemShapes, () -> Unit) -> Unit)

@Composable
private fun DeviceList(source: Source, edges: PaddingValues) {
  val now by produceState(clock()) {
    while (true) {
      delay(REFRESH_MILLIS)
      value = clock()
    }
  }
  val list = rememberLazyListState()
  val entries = entriesOf(source, now)

  LazyColumn(Modifier.fillMaxSize().padding(edges), list, PaddingValues(16.dp, 8.dp, 16.dp, 16.dp),
    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    item { TopCards(source) }
    itemsIndexed(entries, { _, entry -> entry.key }) { n, entry ->
      Box(Modifier.animateItem()) {
        entry.draw(ListItemDefaults.segmentedShapes(n, entries.size)) {
          // What is tapped stays in its place, also when the stack above it folds away
          val place = list.layoutInfo.visibleItemsInfo.find { it.key == entry.key }?.offset ?: 0
          entry.tap()
          list.requestScrollToItem(1 + entriesOf(source, now).indexOfFirst { it.key == entry.key }, -place)
        }
      }
    }
  }
}

// Groups that fold out, except that a device alone in its group is shown right away.
private fun entriesOf(source: Source, now: Long) = buildList {
  val found = source.heard().sortedBy { it.firstHeard }.sortedByDescending { it.best }.groupBy { it.group }
  for (group in source.order(found.keys)) {
    val devices = found[group].orEmpty()
    val icon = source.icons[group] ?: source.icon
    val isAlone = devices.size == 1
    val isUnfolded = group == source.unfolded
    if (!isAlone) add(Entry("group $group", { source.toggle(group) }) { shapes, onClick ->
      CardRow(source.cardOf(group, devices), icon, isUnfolded, shapes, onClick) {
        Icon(painterResource(R.drawable.unfold), null, Modifier.rotate(if (isUnfolded) 180f else 0f))
        devices.firstOrNull()?.let { Signal(source, it) }  // The loudest
      }
    })
    if (!isAlone && !isUnfolded) continue
    for (device in devices) {
      val isOpen = device.id == source.opened
      add(Entry("device ${device.id}", { source.open(device, isAlone) }) { shapes, onClick ->
        CardRow(source.cardOf(device, isAlone), icon, isOpen, shapes, onClick) { Signal(source, device) }
      })
      if (isOpen) add(Entry("details ${device.id}") { shapes, _ -> Details(source, device, now, shapes) })
    }
  }
}

@Composable
private fun cardColors() = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

// The switches, next to each other if they fit, and below them what there is to know.
@Composable
private fun TopCards(source: Source) {
  val shapes = ListItemDefaults.segmentedShapes(0, 1)
  Column(Modifier.padding(bottom = 14.dp), Arrangement.spacedBy(8.dp)) {
    if (source.switches.isNotEmpty()) FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
      for (toggle in source.switches) {
        val width = Modifier.weight(toggle.name.length + 14f)  // The switch itself is about as wide as 14 letters
        SegmentedListItem(checked = toggle.isOn, onCheckedChange = { toggle.flip() }, shapes, width, colors = cardColors(),
          trailingContent = { Switch(toggle.isOn, null) }) {
          Text(toggle.name, softWrap = false, style = MaterialTheme.typography.labelLarge)
        }
      }
    }
    for (note in source.notes) {
      SegmentedListItem(shapes, colors = cardColors(),
        trailingContent = { if (note.button != "") Button(note.press) { Text(note.button) } }) { Text(note.text) }
    }
  }
}

// A card of the list, for a group or for a device.
@Composable
private fun CardRow(card: Card, icon: Int, isOpen: Boolean, shapes: ListItemShapes, onClick: () -> Unit, end: @Composable () -> Unit) {
  SegmentedListItem(selected = isOpen, onClick = onClick, shapes = shapes, colors = cardColors(),
    leadingContent = { Block(card, icon) },
    trailingContent = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { end() }
    }) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (card.marks.isEmpty() && card.rest == "") return@Column
      // One line, without the labels that do not fit
      FlowRow(Modifier, Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically, maxLines = 1) {
        for (mark in card.marks) {
          Coloured(mark.tone, MaterialTheme.shapes.extraSmall) {
            Text(mark.text, Modifier.padding(6.dp, 1.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
          }
        }
        Text(card.rest, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
          maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

@Composable
private fun Coloured(tone: Tone, shape: Shape, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val ink = when (tone) {
    Tone.PLAIN -> MaterialTheme.colorScheme.onSurfaceVariant
    Tone.WEAK, Tone.SIDE_DOOR -> Color.Black
    else -> Color.White
  }
  Surface(modifier, shape, COLOURS[tone] ?: MaterialTheme.colorScheme.surfaceContainerHighest, ink, content = content)
}

@Composable
private fun Block(card: Card, icon: Int) {
  Coloured(card.tone, MaterialTheme.shapes.medium, Modifier.size(48.dp * LocalDensity.current.fontScale)) {
    Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
      if (card.number == "") Icon(painterResource(icon), null) else Text(card.number, style = MaterialTheme.typography.titleMedium)
      if (card.note != "") Text(card.note, style = MaterialTheme.typography.labelSmall)
    }
  }
}

@Composable
private fun Signal(source: Source, device: Device) {
  if (source.unit == "") return
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.height(16.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
      for (bar in 1..BARS) {
        val isFull = device.latest.level >= NO_BARS + bar * BAR_STEP
        val colour = if (isFull) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        Box(Modifier.width(4.dp).fillMaxHeight(bar.toFloat() / BARS).background(colour, MaterialTheme.shapes.extraSmall))
      }
    }
    Text("${device.latest.level}", style = MaterialTheme.typography.labelSmall)
  }
}

@Composable
private fun Details(source: Source, device: Device, now: Long, shapes: ListItemShapes) {
  val strength = if (source.unit != "") mapOf("Best signal" to "${device.best} ${source.unit}") else emptyMap()
  val facts = device.facts + strength + mapOf(
    "Heard" to "${device.times} times",
    "First heard" to ago(now - device.firstHeard),
    "Last heard" to ago(now - device.lastHeard))
  SegmentedListItem(shapes, colors = cardColors()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (source.unit != "") Levels(device.levels)
      device.latest.station?.let {
        Button({ source.play(it) }, Modifier.fillMaxWidth()) { Text(if (source.playing == it) "Stop" else "Listen") }
      }
      for ((label, value) in facts) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
          Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
          Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
        }
      }
    }
  }
}

// The latest signal strengths, newest on the right.
@Composable
private fun Levels(levels: List<Int>) {
  Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
    for (level in List(LEVELS_KEPT - levels.size) { QUIETEST } + levels) {
      val share = ((level - QUIETEST).toFloat() / (LOUDEST - QUIETEST)).coerceIn(0.03f, 1f)
      Box(Modifier.weight(1f).fillMaxHeight(share).background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall))
    }
  }
}

private fun ago(millis: Long): String {
  val seconds = millis / 1000
  return if (seconds < 60) "$seconds s ago" else "${seconds / 60} min ${seconds % 60} s ago"
}
