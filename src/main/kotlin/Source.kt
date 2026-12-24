package nl.valdetect

import android.Manifest.permission.*
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.*
import java.util.concurrent.*

const val SECOND = 1000L
val LOCATION = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)

// The cards at the top of a tab: a switch, or something to know, with a button if there is something to do about it.
class Toggle(val name: String, val isOn: Boolean, val flip: () -> Unit)
class Note(val text: String, val button: String = "", val press: () -> Unit = {})

// A radio to list devices from. Each one is a tab, and only the one on the screen is listening.
abstract class Source(protected val context: Context, val name: String, val icon: Int, val unit: String, val permissions: List<String>,
  val icons: Map<String, Int> = emptyMap(),  // For groups that have one of their own
  private val worker: ExecutorService = Executors.newSingleThreadExecutor()) {
  val devices = Devices()
  var problem by mutableStateOf<Note?>(null)  // What is in the way of hearing anything
    protected set
  protected var isOn by mutableStateOf<Boolean?>(null)  // Null for the dongle, and for a radio the app may not use yet
  var playing by mutableStateOf<Station?>(null)
    protected set
  var unfolded by mutableStateOf("")  // The one group to show the devices of
    protected set
  var opened by mutableStateOf("")  // The one device to show everything about
    protected set
  @Volatile protected var activity: Activity? = null  // Only while this is the tab on the screen
    private set
  protected val isOnScreen get() = activity != null
  private val location = context.getSystemService(LocationManager::class.java)

  open val switches get() = listOfNotNull(isOn?.let { Toggle(name, it) { go(Intent(switchPlace())) } })
  open val notes get() = listOfNotNull(problem)

  open fun start(activity: Activity) {
    this.activity = activity
    worker.execute {
      while (isOnScreen) {
        listen()
        if (isOnScreen) Thread.sleep(SECOND)
      }
      rest()
    }
  }

  open fun stop() {
    activity = null
  }

  protected abstract fun listen()  // Called every second
  protected open fun rest() {}

  // Where Android asks whether to turn the radio on or off.
  protected open fun switchPlace() = ""

  private fun go(place: Intent) {
    activity?.startActivity(place)
  }

  open fun heard() = devices.all()

  // The groups to show, given the ones with something in them, strongest first.
  open fun order(found: Set<String>): Collection<String> = found

  open fun cardOf(group: String, devices: List<Device>): Card {
    val marks = devices.flatMap { marksOf(it.facts) }.filter { it.tone != Tone.PLAIN }.distinct().sortedByDescending { it.tone }
    val names = devices.map { it.name }.distinct() - group
    return Card(group, marks, names.joinToString(), note = if (devices.isEmpty()) "" else "${devices.size}")
  }

  // A device alone in its group says which one that is. Otherwise that is right above it.
  open fun cardOf(device: Device, isAlone: Boolean): Card {
    val texts = listOf(device.name, device.group, device.where).distinct().filter { it != "" && (isAlone || it != device.group) }
    val channel = device.name.substringAfter("Channel ", "").substringBefore(' ')
    return Card(texts.firstOrNull() ?: device.id, marksOf(device.facts - "Band"), texts.drop(1).joinToString(), channel,
      device.facts["Band"].orEmpty())
  }

  fun toggle(group: String) {
    playing = null
    opened = ""
    unfolded = if (unfolded == group) "" else group
  }

  // A device alone in its group takes that along, so it stays in sight when others turn up.
  fun open(device: Device, isAlone: Boolean) {
    playing = null
    opened = if (opened == device.id) "" else device.id
    unfolded = if (isAlone && opened == "") "" else device.group
  }

  fun play(station: Station) {
    playing = if (playing == station) null else station
  }

  // Looks for what is in the way of hearing anything. That the radio is off already shows at its switch.
  protected fun isReady(isOn: Boolean): Boolean {
    val isAllowed = permissions.all { context.checkSelfPermission(it) == PERMISSION_GRANTED }
    val app = Uri.fromParts("package", context.packageName, null)
    this.isOn = isOn.takeIf { isAllowed }
    problem = when {
      !isAllowed -> Note("$name needs your permission", "Allow") { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) }
      isOn && ACCESS_FINE_LOCATION in permissions && !location.isLocationEnabled ->
        Note("Android needs location on for this", "Turn on") { go(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
      else -> null
    }
    return isOn && problem == null
  }
}

// Who made the hardware behind an address. The list is Wireshark's, by the first 6, 7 or 9 digits.
class Makers(private val context: Context) {
  private val names by lazy {
    context.assets.open("makers.txt").bufferedReader().useLines { lines ->
      lines.associate { it.substringBefore(' ') to it.substringAfter(' ') }
    }
  }

  fun of(address: String): String? {
    val digits = address.replace(":", "").lowercase()
    if (digits[1] in "2367abef") return null  // Made up by the device, so it names nobody
    return listOf(9, 7, 6).firstNotNullOfOrNull { names[digits.take(it)] }
  }
}
