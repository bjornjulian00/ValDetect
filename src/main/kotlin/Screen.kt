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
  // Has to depend on the time in here, or it only looks once
  val found = remember(now) { source.heard().sortedBy { it.firstHeard }.sortedByDescending { it.best }.groupBy { it.group } }
  val (heard, unheard) = source.order(found.keys).partition { it in found }
  val groups = heard.map { found.getValue(it) }

  LazyColumn(Modifier.fillMaxSize().padding(edges), list, PaddingValues(16.dp, 8.dp, 16.dp, 16.dp),
    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    item { TopCards(source) }
    for (section in sectionsOf(source, groups, now)) itemsIndexed(section, { _, entry -> entry.key }) { n, entry ->
      Box(Modifier.animateItem().padding(bottom = if (n == section.lastIndex) 14.dp else 0.dp)) {
        entry.draw(ListItemDefaults.segmentedShapes(n, section.size)) {
          // What is tapped stays in its place, also when the stack above it folds away
          val place = list.layoutInfo.visibleItemsInfo.find { it.key == entry.key }?.offset ?: 0
          entry.tap()
          list.requestScrollToItem(1 + sectionsOf(source, groups, now).flatten().indexOfFirst { it.key == entry.key }, -place)
        }
      }
    }
    if (unheard.isNotEmpty()) item { Unheard(source, unheard) }
  }
}

// Groups fold out, except that a device alone in its group is shown right away. What is unfolded stands apart from the rest.
private fun sectionsOf(source: Source, groups: List<List<Device>>, now: Long): List<List<Entry>> {
  val sections = mutableListOf(mutableListOf<Entry>())
  for (devices in groups) {
    val group = devices.first().group
    val icon = source.icons[group] ?: source.icon
    val isAlone = devices.size == 1
    val isUnfolded = group == source.unfolded
    if (isUnfolded) sections.add(mutableListOf())
    val section = sections.last()
    if (!isAlone) section.add(Entry("group $group", { source.toggle(group) }) { shapes, onClick ->
      CardRow(source.cardOf(group, devices), icon, isUnfolded, shapes, onClick) {
        Icon(painterResource(R.drawable.unfold), null, Modifier.rotate(if (isUnfolded) 180f else 0f))
        Signal(source, devices.first())  // The loudest
      }
    })
    for (device in if (isAlone || isUnfolded) devices else emptyList()) {
      val isOpen = device.id == source.opened
      section.add(Entry("device ${device.id}", { source.open(device, isAlone) }) { shapes, onClick ->
        CardRow(source.cardOf(device, isAlone), icon.takeIf { isAlone }, isOpen, shapes, onClick) { Signal(source, device) }
      })
      if (isOpen) section.add(Entry("details ${device.id}") { shapes, _ -> Details(source, device, now, shapes) })
    }
    if (isUnfolded) sections.add(mutableListOf())
  }
  return sections
}

// What is open or on is only a little lighter. The colours of the phone are for the switches and the signal.
@Composable
private fun cardColors() = ListItemDefaults.segmentedColors(
  containerColor = MaterialTheme.colorScheme.surfaceContainer,
  selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
  selectedContentColor = MaterialTheme.colorScheme.onSurface,
  selectedTrailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant)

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
      if (note.button == "") Text(note.text, Modifier.padding(16.dp, 8.dp), MaterialTheme.colorScheme.onSurfaceVariant)
      else SegmentedListItem(shapes, colors = cardColors(), trailingContent = { Button(note.press) { Text(note.button) } }) {
        Text(note.text)
      }
    }
  }
}

// Groups without anything in them yet. Picking one makes the dongle listen there only.
@Composable
private fun Unheard(source: Source, groups: List<String>) {
  Column {
    Text("Nothing heard yet", Modifier.padding(16.dp, 8.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      for (group in groups) FilterChip(group == source.unfolded, { source.toggle(group) }, { Text(group) },
        leadingIcon = { Icon(painterResource(source.icons[group] ?: source.icon), null, Modifier.size(FilterChipDefaults.IconSize)) })
    }
  }
}

// A card of the list, for a group or for a device.
@Composable
private fun CardRow(card: Card, icon: Int?, isOpen: Boolean, shapes: ListItemShapes, onClick: () -> Unit, end: @Composable () -> Unit) {
  SegmentedListItem(selected = isOpen, onClick = onClick, shapes = shapes, colors = cardColors(),
    leadingContent = { Block(card.note, icon) },
    trailingContent = {
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { end() }
    }) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      // Both are one line, and leave out what does not fit
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), maxLines = 1) {
        Text(card.title, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium, maxLines = 1,
          overflow = TextOverflow.Ellipsis)
        Text(card.aside, Modifier.alignByBaseline(), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
          style = MaterialTheme.typography.bodyMedium)
      }
      if (card.marks.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), maxLines = 1) {
        for (mark in card.marks) Bubble(mark)
      }
    }
  }
}

// A label of a card. Only an alert has a solid colour, so that it stands out from the rest.
@Composable
private fun Bubble(mark: Mark) {
  val colour = COLOURS[mark.tone]
  val (back, ink) = when {
    colour == null -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    mark.tone == Tone.ALERT -> colour to Color.White
    isSystemInDarkTheme() -> colour.copy(alpha = 0.35f) to lerp(colour, Color.White, 0.6f)
    else -> colour.copy(alpha = 0.25f) to lerp(colour, Color.Black, 0.6f)
  }
  Surface(shape = MaterialTheme.shapes.extraSmall, color = back, contentColor = ink) {
    Text(mark.text, Modifier.padding(6.dp, 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
  }
}

// The picture of a card, or a short note such as "5 GHz" in its place.
@Composable
private fun Block(note: String, icon: Int?) {
  val size = Modifier.size(44.dp * LocalDensity.current.fontScale)
  if (icon == null && note == "") return Spacer(size)
  val colours = MaterialTheme.colorScheme
  Surface(size, MaterialTheme.shapes.medium, colours.surfaceContainerHighest, colours.onSurfaceVariant) {
    Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
      if (icon != null) Icon(painterResource(icon), null) else Text(note.substringBefore(' '), style = MaterialTheme.typography.titleSmall)
      if (' ' in note) Text(note.substringAfter(' '), style = MaterialTheme.typography.labelSmall)
    }
  }
}

@Composable
private fun Signal(source: Source, device: Device) {
  if (source.unit == "") return
  Row(Modifier.height(18.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
    for (bar in 1..BARS) {
      val isFull = device.latest.level >= NO_BARS + bar * BAR_STEP
      val colour = if (isFull) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
      Box(Modifier.width(4.dp).fillMaxHeight(bar.toFloat() / BARS).background(colour, MaterialTheme.shapes.extraSmall))
    }
  }
}

@Composable
private fun Details(source: Source, device: Device, now: Long, shapes: ListItemShapes) {
  val facts = device.facts + mapOf(
    "Heard" to "${device.times} times",
    "First heard" to ago(now - device.firstHeard),
    "Last heard" to ago(now - device.lastHeard))
  SegmentedListItem(shapes, colors = cardColors()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (source.unit != "") Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(24.dp), Alignment.Bottom) {
        Column {
          Text("${device.latest.level} ${source.unit}", style = MaterialTheme.typography.headlineSmall)
          Text("Best ${device.best} ${source.unit}", color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        }
        Levels(device.levels)
      }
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
  Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
    for ((n, level) in (List(LEVELS_KEPT - levels.size) { QUIETEST } + levels).withIndex()) {
      val share = ((level - QUIETEST).toFloat() / (LOUDEST - QUIETEST)).coerceIn(0.03f, 1f)
      val colour = if (n == LEVELS_KEPT - 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
      Box(Modifier.weight(1f).fillMaxHeight(share).background(colour, MaterialTheme.shapes.extraSmall))
    }
  }
}

private fun ago(millis: Long): String {
  val seconds = millis / 1000
  return if (seconds < 60) "$seconds s ago" else "${seconds / 60} min ${seconds % 60} s ago"
}
