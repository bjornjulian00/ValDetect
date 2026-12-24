package detector.app

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import detector.*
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
    listOf(RadioSource(this, "Radio", R.drawable.radio, RADIO), RadioSource(this, "Cellular", R.drawable.tower, CELLULAR),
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
fun Screen(sources: List<Source>, first: Int = 0) {
  var tab by rememberSaveable { mutableIntStateOf(first) }
  val source = sources[tab]
  val context = LocalContext.current
  val activity = LocalActivity.current ?: return

  LifecycleStartEffect(source) {
    source.start(activity)
    onStopOrDispose { source.stop() }
  }

  MaterialExpressiveTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) {
    Scaffold(
      topBar = { Controls(source) },
      bottomBar = {
        ShortNavigationBar {
          for ((n, it) in sources.withIndex()) {
            ShortNavigationBarItem(n == tab, { tab = n }, { Icon(painterResource(it.icon), null) }, { Text(it.name) })
          }
        }
      }) { edges -> key(tab) { DeviceList(source, edges) } }
  }
}

@Composable
private fun Controls(source: Source) {
  Row(Modifier.windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(16.dp, 4.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (source.unit != "") FilterChip(source.known != null, source::toggleNew, { Text("Only new") })
    source.isActive?.let { FilterChip(it, source::toggleActive, { Text("Active scan") }) }
    Text(source.tuned, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    source.isOn?.let { Switch(it, { source.flip() }, Modifier.semantics { contentDescription = source.name }) }
  }
}

// Groups that fold out, except that a device alone in its group is shown right away.
@Composable
private fun DeviceList(source: Source, edges: PaddingValues) {
  var now by remember { mutableLongStateOf(clock()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(REFRESH_MILLIS)
      now = clock()
    }
  }

  val found = remember(now, source.known) {
    val shown = source.devices.all().filter { it.id !in source.known.orEmpty() }
    shown.sortedBy { it.firstHeard }.sortedByDescending { it.best }.groupBy { it.group }
  }
  // Each row has a key, and is drawn in the shape that fits its place
  val rows = ArrayList<Pair<String, @Composable (ListItemShapes) -> Unit>>()
  for (group in source.order(found.keys)) {
    val devices = found[group].orEmpty()
    val isAlone = devices.size == 1
    val isUnfolded = group in source.unfolded
    if (!isAlone) rows.add("group $group" to { Header(source, group, devices, isUnfolded, it) { source.toggle(group) } })
    if (!isAlone && !isUnfolded) continue
    for (device in devices) {
      val isOpen = source.opened == device.id
      rows.add("device ${device.id}" to {
        DeviceRow(source, device, isAlone, isOpen, it) { source.open(device, isAlone) }
      })
      if (isOpen) rows.add("details ${device.id}" to { Details(source, device, now, it) })
    }
  }

  LazyColumn(Modifier.fillMaxSize().padding(edges), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp),
    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    source.problem?.let { item("problem") { ProblemCard(it) } }
    itemsIndexed(rows, { _, (key) -> key }) { n, (_, row) ->
      Box(Modifier.animateItem()) { row(ListItemDefaults.segmentedShapes(n, rows.size)) }
    }
  }
}

@Composable
private fun cardColors() = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

@Composable
private fun ProblemCard(problem: Problem) {
  SegmentedListItem(ListItemDefaults.segmentedShapes(0, 1), Modifier.padding(bottom = 16.dp), colors = cardColors(),
    trailingContent = { if (problem.button != "") Button(problem.solve) { Text(problem.button) } }) { Text(problem.text) }
}

// Shows the loudest of everything in the group.
@Composable
private fun Header(source: Source, group: String, devices: List<Device>, isUnfolded: Boolean, shapes: ListItemShapes, onClick: () -> Unit) {
  val marks = devices.flatMap { marksOf(it.facts) }.filter { it.tone != Tone.PLAIN }.distinct().sortedByDescending { it.tone }
  val count = if (devices.isEmpty()) "" else "${devices.size} ${source.parts}".trim()
  val names = if (source.parts != "") emptyList() else devices.map { it.name }.distinct() - group
  SegmentedListItem(selected = isUnfolded, onClick = onClick, shapes = shapes, colors = cardColors(),
    leadingContent = { Block(marks, source.icons[group] ?: source.icon, "", count) },
    trailingContent = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.unfold), null, Modifier.rotate(if (isUnfolded) 180f else 0f))
        if (devices.isNotEmpty() && source.unit != "") Signal(devices.first().latest.level)
      }
    }) { Lines(group, marks, names.joinToString()) }
}

@Composable
private fun DeviceRow(source: Source, device: Device, isAlone: Boolean, isOpen: Boolean, shapes: ListItemShapes, onClick: () -> Unit) {
  // An access point goes by the name of its network, unless that is right above it
  val texts = when {
    !isAlone -> listOf(device.name, device.where) - device.group
    source.parts != "" -> listOf(device.group, device.where)
    else -> listOf(device.name, device.group, device.where).distinct()
  }.filter { it != "" }
  val marks = marksOf(if (isAlone) device.facts - "Standard" else device.facts)
  val colouring = if (isAlone || source.parts == "") marks else emptyList()
  val band = device.facts["Band"].orEmpty().substringBefore(" (")
  SegmentedListItem(selected = isOpen, onClick = onClick, shapes = shapes, colors = cardColors(),
    leadingContent = { Block(colouring, source.icons[device.group] ?: source.icon, channelOf(device), band) },
    trailingContent = { if (source.unit != "") Signal(device.latest.level) }) {
    Lines(texts.firstOrNull() ?: device.id, marks, texts.drop(1).joinToString())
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

// The channel in the loudest colour, or a picture of what it is.
@Composable
private fun Block(marks: List<Mark>, icon: Int, channel: String, below: String) {
  val size = 48.dp * LocalDensity.current.fontScale
  Coloured(marks.firstOrNull()?.tone ?: Tone.PLAIN, MaterialTheme.shapes.medium, Modifier.size(size)) {
    Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
      if (channel == "") Icon(painterResource(icon), null) else Text(channel, style = MaterialTheme.typography.titleMedium)
      if (below != "") Text(below, style = MaterialTheme.typography.labelSmall)
    }
  }
}

@Composable
private fun Lines(title: String, marks: List<Mark>, rest: String) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (marks.isEmpty() && rest == "") return@Column
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
      for (mark in marks) {
        Coloured(mark.tone, MaterialTheme.shapes.extraSmall) {
          Text(mark.text, Modifier.padding(6.dp, 1.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        }
      }
      Text(rest, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun Signal(level: Int) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.height(16.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
      for (bar in 1..BARS) {
        val isFull = level >= NO_BARS + bar * BAR_STEP
        val colour = if (isFull) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        Box(Modifier.width(4.dp).fillMaxHeight(bar.toFloat() / BARS).background(colour, MaterialTheme.shapes.extraSmall))
      }
    }
    Text("$level", style = MaterialTheme.typography.labelSmall)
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
