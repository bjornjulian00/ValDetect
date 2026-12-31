package nl.valdetect

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

const val REFRESH_MILLIS = 500L
const val QUIETEST = -100  // The bottom of the graph
const val LOUDEST = -20
const val GRAPH_MILLIS = LEVELS_KEPT * SECOND
const val GAP_MILLIS = 10 * SECOND  // After this long without a level the line stops

// These mean the same on every phone, so they are the only colours that do not come from the wallpaper.
private val GREEN = Color(0xff388e3c)
private val LIME = Color(0xff8bc34a)
private val YELLOW = Color(0xfffbc02d)
private val ORANGE = Color(0xfff57c00)
private val RED = Color(0xffd32f2f)

// Holds the radios, so that they and what they found outlive the screen.
class App : Application() {
  val sources by lazy { listOf(DongleSource(this), BluetoothSource(this)) }
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setRecentsScreenshotEnabled(false)  // What was found stays out of the list of open apps
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent { Screen((application as App).sources) }
  }

  override fun onDestroy() {
    if (isFinishing) for (source in (application as App).sources) source.end()
    super.onDestroy()
  }
}

@Composable
fun Screen(sources: List<Source>) {
  var tab by rememberSaveable { mutableIntStateOf(0) }
  val source = sources[tab]
  val context = LocalContext.current
  val activity = LocalActivity.current ?: return
  val places = rememberSaveableStateHolder()  // How far each list is scrolled
  val now by produceState(clock()) {
    while (true) {
      delay(REFRESH_MILLIS)
      value = clock()
    }
  }
  val devices = remember(source, now) { source.devices.all() }
  val opened = (devices + source.paused.orEmpty()).find { it.id == source.opened }

  LifecycleStartEffect(source) {
    source.start(activity)
    onStopOrDispose { source.stop() }
  }

  MaterialExpressiveTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) {
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)) { edges ->
      if (opened != null) return@Scaffold DevicePage(source, opened, now, Modifier.padding(edges))
      Column(Modifier.padding(edges)) {
        Tabs(sources.map { it.name }, tab) { tab = it }
        places.SaveableStateProvider(tab) { DeviceList(source, source.paused ?: devices) }
      }
    }
  }
}

@Composable
private fun Tabs(names: List<String>, current: Int, onPick: (Int) -> Unit) {
  val colours = SegmentedButtonDefaults.colors(inactiveContainerColor = Color.Transparent)
  val border = BorderStroke(0.dp, Color.Transparent)
  SingleChoiceSegmentedButtonRow(Modifier.padding(16.dp, 8.dp).fillMaxWidth()
    .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).padding(horizontal = 4.dp)) {
    for ((n, name) in names.withIndex()) {
      SegmentedButton(n == current, { onPick(n) }, CircleShape, colors = colours, border = border, icon = {}) { Text(name) }
    }
  }
}

@Composable
private fun DeviceList(source: Source, devices: List<Device>) {
  val shown = source.sorted(devices.filter { source.picked == "" || it.group == source.picked })
  LazyColumn(Modifier.fillMaxSize()) {
    item { TopCards(source) }
    stickyHeader {
      Column(Modifier.background(MaterialTheme.colorScheme.background)) {
        Strip(source, devices, shown.size)
        Groups(source, devices.groupingBy { it.group }.eachCount())
        HorizontalDivider(Modifier.padding(top = 4.dp), color = faint)
      }
    }
    item { Spacer(Modifier.height(12.dp)) }
    itemsIndexed(shown) { n, device -> DeviceRow(source, device, isFirst = n == 0, isLast = n == shown.lastIndex) }
    if (shown.isEmpty()) item {
      Text("Nothing heard yet", Modifier.fillMaxWidth().padding(48.dp), MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center)
    }
    item { BottomSpace() }
  }
}

// As high as the bar at the bottom of the phone, so that everything else can be scrolled out from behind it.
@Composable
private fun BottomSpace() = Spacer(Modifier.padding(bottom = 16.dp).windowInsetsBottomHeight(WindowInsets.navigationBars))

// The switches, next to each other if they fit, and below them what there is to know.
@Composable
private fun TopCards(source: Source) {
  val shapes = ListItemDefaults.segmentedShapes(0, 1)
  val colours = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
  Column(Modifier.padding(16.dp, 0.dp, 16.dp, 4.dp), Arrangement.spacedBy(8.dp)) {  // Never without height, or the list starts below it
    if (source.switches.isNotEmpty()) FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
      for (toggle in source.switches) {
        val width = Modifier.weight(toggle.name.length + 14f)  // The switch itself is about as wide as 14 letters
        SegmentedListItem(checked = toggle.isOn, onCheckedChange = { toggle.flip() }, shapes, width, colors = colours,
          trailingContent = { Switch(toggle.isOn, null) }) {
          Text(toggle.name, softWrap = false, style = MaterialTheme.typography.labelLarge)
        }
      }
    }
    for (note in source.notes) {
      SegmentedListItem(shapes, colors = colours, trailingContent = {
        if (note.press == null) Text(note.end, style = MaterialTheme.typography.labelLarge) else Button(note.press) { Text(note.end) }
      }) {
        Text(note.text, style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

// How many there are, in which order, and a way to make the list stand still.
@Composable
private fun Strip(source: Source, devices: List<Device>, shown: Int) {
  Row(Modifier.padding(16.dp, 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    val count = if (devices.size == 1) "1 device" else "${devices.size} devices"
    Text(if (shown == devices.size) count else "$shown of $count", Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.bodyMedium)
    AssistChip({ source.order = Order.entries[(source.order.ordinal + 1) % Order.entries.size] }, { Text("${source.order.label} ↕") },
      shape = CircleShape, colors = AssistChipDefaults.assistChipColors(MaterialTheme.colorScheme.surfaceContainer), border = null)
    FilledIconToggleButton(source.paused != null, { pause -> source.paused = if (pause) devices else null }) {
      if (source.paused == null) Icon(painterResource(R.drawable.pause), "Pause") else Icon(painterResource(R.drawable.play), "Resume")
    }
  }
}

// Those with something in them come first. Picking one makes the dongle listen for that only.
@Composable
private fun Groups(source: Source, counts: Map<String, Int>) {
  Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
    for (group in source.groups.sortedBy { it !in counts }) {
      val isPicked = group == source.picked
      FilterChip(isPicked, { source.picked = if (isPicked) "" else group }, { Text(listOfNotNull(group, counts[group]).joinToString(" ")) },
        shape = CircleShape)
    }
  }
}

@Composable
private fun DeviceRow(source: Source, device: Device, isFirst: Boolean, isLast: Boolean) {
  val top = if (isFirst) 16.dp else 0.dp
  val bottom = if (isLast) 16.dp else 0.dp
  Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(top, top, bottom, bottom))
    .background(MaterialTheme.colorScheme.surfaceContainer).clickable { source.open(device.id) }) {
    Row(Modifier.padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      About(device, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
        Text("${device.level} ${source.unit}", color = inkOf(colourOf(device.level)), style = MaterialTheme.typography.labelLarge)
        Meter(device.level, Modifier.size(72.dp, 4.dp))
      }
    }
    if (!isLast) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = faint)
  }
}

// The name of a device with its labels, and a line about it.
@Composable
private fun About(device: Device, style: TextStyle, modifier: Modifier) {
  Column(modifier, Arrangement.spacedBy(2.dp)) {
    FlowRow(Modifier, Arrangement.spacedBy(6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
      Text(device.name, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
      for (mark in marksOf(device.facts)) Label(mark)
    }
    Text(lineOf(device), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun Label(mark: Mark) {
  val ink = when (mark.tone) {
    Tone.PLAIN -> MaterialTheme.colorScheme.onSurfaceVariant
    Tone.SAFE -> inkOf(GREEN)
    Tone.WEAK -> inkOf(YELLOW)
    Tone.ALERT -> inkOf(RED)
  }
  Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = ink,
    border = BorderStroke(1.dp, ink.copy(alpha = 0.3f))) {
    Text(mark.text, Modifier.padding(6.dp, 2.dp), style = MaterialTheme.typography.labelSmall)
  }
}

private fun colourOf(level: Int) = when {
  level > -60 -> GREEN
  level > -70 -> LIME
  level > -80 -> YELLOW
  level > -90 -> ORANGE
  else -> RED
}

// The same colour, made lighter or darker until it is easy to read.
@Composable
private fun inkOf(colour: Color): Color {
  if (isSystemInDarkTheme()) return generateSequence(colour) { lerp(it, Color.White, 0.1f) }.first { it.luminance() > 0.3f }
  return generateSequence(colour) { lerp(it, Color.Black, 0.1f) }.first { it.luminance() < 0.1f }
}

private val faint @Composable get() = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

@Composable
private fun Meter(level: Int, modifier: Modifier) {
  Box(modifier.clip(CircleShape).background(faint)) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(shareOf(level)).background(colourOf(level)))
  }
}

// From 0 for the quietest to 1 for the loudest.
private fun shareOf(level: Int) = ((level - QUIETEST).toFloat() / (LOUDEST - QUIETEST)).coerceIn(0f, 1f)

// Everything about one device.
@Composable
private fun DevicePage(source: Source, device: Device, now: Long, modifier: Modifier) {
  BackHandler { source.open("") }
  Column(modifier) {
    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton({ source.open("") }) { Icon(painterResource(R.drawable.back), "Back") }
      Text(source.name, style = MaterialTheme.typography.titleMedium)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
      Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          About(device, MaterialTheme.typography.titleLarge, Modifier.weight(1f))
          Text("${device.level} ${source.unit}", color = inkOf(colourOf(device.level)), style = MaterialTheme.typography.headlineSmall)
        }
        Meter(device.level, Modifier.fillMaxWidth().height(6.dp))
        device.latest.station?.let { station ->
          val isPlaying = source.playing == station
          Button({ source.playing = station.takeIf { !isPlaying } }, Modifier.fillMaxWidth()) { Text(if (isPlaying) "Stop" else "Listen") }
        }
      }
      val actions = source.actionsFor(device)
      if (actions.isNotEmpty()) Actions(actions, source.busyWith)
      val advice = adviceOn(device.facts)
      if (advice.isNotEmpty()) Panel {
        Text("What to do", style = MaterialTheme.typography.titleSmall)
        for (text in advice) Text(text, style = MaterialTheme.typography.bodyMedium)
      }
      Panel {
        Text("Signal, last two minutes", style = MaterialTheme.typography.titleSmall)
        Graph(device.levels, now)
      }
      Panel {
        Facts(device.facts + mapOf(
          "Strongest" to "${device.best} ${source.unit}",
          "Heard" to "${device.times}×",
          "First heard" to ago(now - device.firstHeard),
          "Last heard" to ago(now - device.lastHeard)))
      }
      BottomSpace()
    }
  }
}

// Those with a warning only happen after a yes.
@Composable
private fun Actions(actions: List<Action>, busyWith: String?) {
  var asked by remember { mutableStateOf<Action?>(null) }
  Panel {
    Text(busyWith?.let { "$it…" } ?: "Check it", style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) {
      for (action in actions) FilledTonalButton({ if (action.warning == null) action.press() else asked = action },
        enabled = busyWith == null) { Text(action.name) }
    }
  }
  val action = asked ?: return
  AlertDialog({ asked = null }, title = { Text("${action.name}?") }, text = { Text(action.warning.orEmpty()) },
    dismissButton = { TextButton({ asked = null }) { Text("Cancel") } },
    confirmButton = {
      TextButton({
        asked = null
        action.press()
      }) { Text("Continue") }
    })
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
  Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
  }
}

// Two next to each other, unless one is long.
@Composable
private fun Facts(facts: Map<String, String>) {
  SelectionContainer {
    FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(12.dp), maxItemsInEachRow = 2) {
      for ((label, value) in facts) {
        val width = if (value.length > 20) Modifier.fillMaxWidth() else Modifier.weight(1f)
        Column(width, horizontalAlignment = Alignment.CenterHorizontally) {
          Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
          Text(label.uppercase(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
      }
    }
  }
}

@Composable
private fun Graph(levels: List<Level>, now: Long) {
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.labelSmall.copy(MaterialTheme.colorScheme.onSurfaceVariant)
  val (ink, rule) = MaterialTheme.colorScheme.primary to faint
  Canvas(Modifier.fillMaxWidth().height(140.dp).padding(vertical = 8.dp)) {
    val left = 36.dp.toPx()
    fun heightOf(level: Int) = size.height * (1 - shareOf(level))
    for (level in QUIETEST..LOUDEST step 20) {
      val text = measurer.measure("$level", style)
      drawText(text, topLeft = Offset(0f, heightOf(level) - text.size.height / 2))
      drawLine(rule, Offset(left, heightOf(level)), Offset(size.width, heightOf(level)))
    }
    val line = Path()
    var before = 0L
    for (point in levels.filter { now - it.time < GRAPH_MILLIS }) {
      val x = size.width - (size.width - left) * (now - point.time) / GRAPH_MILLIS
      if (point.time - before > GAP_MILLIS) line.moveTo(x, heightOf(point.level))
      line.lineTo(x, heightOf(point.level))
      before = point.time
    }
    drawPath(line, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

private fun ago(millis: Long): String {
  val seconds = millis / 1000
  return if (seconds < 60) "$seconds s ago" else "${seconds / 60} min ${seconds % 60} s ago"
}
