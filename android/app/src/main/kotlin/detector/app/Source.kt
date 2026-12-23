package detector.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.*
import detector.Device
import detector.Devices
import detector.Station
import java.util.concurrent.Executors

const val SECOND = 1000L
val LOCATION = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)

fun counted(count: Int, thing: String) = if (count == 1) "1 $thing" else "$count ${thing}s"

// The button at the top right.
class Action(val label: String, val run: () -> Unit)

// A radio to list devices from. Each one is a tab, and only the one on the screen is listening.
abstract class Source(protected val context: Context, val name: String, val icon: Int, val unit: String, val permissions: List<String>) {
  val devices = Devices()
  var status by mutableStateOf("")
    protected set
  var action by mutableStateOf<Action?>(null)
    protected set
  var unfolded by mutableStateOf(emptySet<String>())
    protected set
  var opened by mutableStateOf("")  // The device to show everything about
    protected set
  var known by mutableStateOf<Set<String>?>(null)  // What to leave out, while only new devices are shown
    private set
  @Volatile protected var activity: Activity? = null  // Only while this is the tab on the screen
    private set
  protected val isOnScreen get() = activity != null
  private val worker = Executors.newSingleThreadExecutor()
  private val location = context.getSystemService(LocationManager::class.java)

  fun start(activity: Activity) {
    this.activity = activity
    worker.execute {
      while (isOnScreen) {
        listen()
        Thread.sleep(SECOND)
      }
      rest()
    }
  }

  fun stop() {
    activity = null
  }

  protected abstract fun listen()  // Called every second
  protected open fun rest() {}

  // The groups to show, given the ones with something in them, strongest first.
  open fun order(found: Set<String>): Collection<String> = found

  open fun toggle(group: String) {
    unfolded = if (group in unfolded) unfolded - group else unfolded + group
  }

  // A device alone in its group takes that along, so it stays in sight when others turn up.
  fun open(device: Device, isAlone: Boolean) {
    opened = if (opened == device.id) "" else device.id
    if (isAlone && (device.group in unfolded) != (opened == device.id)) toggle(device.group)
  }

  fun toggleNew() {
    known = if (known == null) devices.all().map { it.id }.toSet() else null
  }

  open fun play(station: Station) {}

  // Says what is in the way of hearing anything, with a button to go and change that.
  protected fun isReady(isOn: Boolean, settings: String): Boolean {
    val app = Uri.fromParts("package", context.packageName, null)
    val (problem, label, place) = when {
      permissions.any { context.checkSelfPermission(it) != PERMISSION_GRANTED } ->
        Triple("$name needs your permission", "Allow", Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
      !isOn -> Triple("$name is off", "Turn on", Intent(settings))
      ACCESS_FINE_LOCATION in permissions && !location.isLocationEnabled ->
        Triple("Android needs location on for this", "Turn on", Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
      else -> return true
    }
    action = Action(label) { context.startActivity(place.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    status = problem
    return false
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
