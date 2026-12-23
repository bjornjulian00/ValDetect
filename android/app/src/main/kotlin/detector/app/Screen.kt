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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import detector.Device
import detector.LEVELS_KEPT
import detector.Station
import detector.clock
import kotlinx.coroutines.delay

const val REFRESH_MILLIS = 500L
const val QUIETEST = -100  // At the bottom of the graph
const val LOUDEST = -20

// Holds the radios, so that they and what they found outlive the screen.
class App : Application() {
  private val makers = Makers(this)
  val sources by lazy { listOf(RadioSource(this), WifiSource(this, makers), BluetoothSource(this, makers), NfcSource(this)) }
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
  val bar = key(tab) { TopAppBarDefaults.exitUntilCollapsedScrollBehavior() }
  val context = LocalContext.current
  val activity = LocalActivity.current ?: return

  LifecycleStartEffect(source) {
    source.start(activity)
    onStopOrDispose { source.stop() }
  }

  MaterialExpressiveTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) {
    Scaffold(
      Modifier.nestedScroll(bar.nestedScrollConnection),
      topBar = {
        MediumFlexibleTopAppBar({ Text(source.name) }, subtitle = { Text(source.status) }, scrollBehavior = bar,
          navigationIcon = { Icon(painterResource(R.drawable.vallem), "Vallem", Modifier.padding(16.dp, 0.dp), MaterialTheme.colorScheme.primary) },
          actions = { source.action?.let { Button(it.run, Modifier.padding(end = 8.dp)) { Text(it.label) } } })
      },
      bottomBar = {
        ShortNavigationBar {
          for ((n, it) in sources.withIndex()) {
            ShortNavigationBarItem(n == tab, { tab = n }, { Icon(painterResource(it.icon), null) }, { Text(it.name) })
          }
        }
      }) { edges -> key(tab) { DeviceList(source, edges) } }
  }
}

// Groups that fold out, except that a device alone in its group is shown right away.
@Composable
private fun DeviceList(source: Source, edges: PaddingValues) {
  var opened by rememberSaveable { mutableStateOf("") }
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
  val rows = ArrayList<Pair<String, @Composable (ListItemShapes) -> Unit>>()  // Each has a key, and is drawn in the shape that fits its place
  for (group in source.order(found.keys)) {
    val devices = found[group].orEmpty()
    val isAlone = devices.size == 1
    val isUnfolded = group in source.unfolded
    if (!isAlone) rows.add("group $group" to { Header(group, devices.size, isUnfolded, it) { source.toggle(group) } })
    if (!isAlone && !isUnfolded) continue
    for (device in devices) {
      val isOpen = if (isAlone) isUnfolded else opened == device.id
      rows.add("device ${device.id}" to {
        DeviceRow(device, source.unit, isAlone, isOpen, it) {
          if (isAlone) source.toggle(group) else opened = if (isOpen) "" else device.id
        }
      })
      if (isOpen) rows.add("details ${device.id}" to { Details(device, source.unit, now, source::play, it) })
    }
  }

  LazyColumn(Modifier.fillMaxSize().padding(edges), contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    if (source.unit != "" && (rows.isNotEmpty() || source.known != null)) {
      item("only new") { FilterChip(source.known != null, source::toggleNew, { Text("Only new") }) }
    }
    itemsIndexed(rows, { _, (key) -> key }) { n, (_, row) ->
      Box(Modifier.animateItem()) { row(ListItemDefaults.segmentedShapes(n, rows.size)) }
    }
  }
}

@Composable
private fun cardColors() = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

@Composable
private fun Header(name: String, count: Int, isUnfolded: Boolean, shapes: ListItemShapes, onClick: () -> Unit) {
  SegmentedListItem(selected = isUnfolded, onClick = onClick, shapes = shapes, colors = cardColors(),
    trailingContent = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$count")
        Icon(painterResource(R.drawable.unfold), null, Modifier.rotate(if (isUnfolded) 180f else 0f))
      }
    }) { Text(name) }
}

@Composable
private fun DeviceRow(device: Device, unit: String, isAlone: Boolean, isOpen: Boolean, shapes: ListItemShapes, onClick: () -> Unit) {
  val isNamesake = device.name == device.group  // Access points are, so below the name of their network they go by the rest
  val (title, subtitle) = when {
    isNamesake && !isAlone -> device.where to null
    isNamesake || !isAlone -> device.name to device.where
    else -> device.name to "${device.group}, ${device.where}"
  }
  SegmentedListItem(selected = isOpen, onClick = onClick, shapes = shapes, colors = cardColors(),
    supportingContent = subtitle?.let { { Text(it) } },
    trailingContent = { if (unit != "") Text("${device.latest.level} $unit") }) { Text(title) }
}

@Composable
private fun Details(device: Device, unit: String, now: Long, onPlay: (Station) -> Unit, shapes: ListItemShapes) {
  val strength = if (unit != "") mapOf("Best signal" to "${device.best} $unit") else emptyMap()
  val facts = device.facts + strength + mapOf(
    "Heard" to "${device.times} times",
    "First heard" to ago(now - device.firstHeard),
    "Last heard" to ago(now - device.lastHeard))
  SegmentedListItem(shapes, colors = cardColors()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (unit != "") Levels(device.levels)
      device.latest.station?.let { Button({ onPlay(it) }, Modifier.fillMaxWidth()) { Text("Listen") } }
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
      val share = (level - QUIETEST).toFloat() / (LOUDEST - QUIETEST)
      Box(Modifier.weight(1f).fillMaxHeight(share.coerceIn(0.03f, 1f)).background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall))
    }
  }
}

private fun ago(millis: Long): String {
  val seconds = millis / 1000
  return if (seconds < 60) "$seconds s ago" else "${seconds / 60} min ${seconds % 60} s ago"
}
