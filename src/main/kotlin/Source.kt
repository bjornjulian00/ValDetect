package nl.valdetect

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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

const val SECOND = 1000L
val LOCATION = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)

// What is in the way of hearing anything, and the button that goes and changes it.
class Problem(val text: String, val button: String = "", val solve: () -> Unit = {})

// A radio to list devices from. Each one is a tab, and only the one on the screen is listening.
abstract class Source(protected val context: Context, val name: String, val icon: Int, val unit: String, val permissions: List<String>,
  val icons: Map<String, Int> = emptyMap(),  // For groups that have one of their own
  private val worker: ExecutorService = Executors.newSingleThreadExecutor()) {
  open val parts = ""  // What a group is made of, if it is one thing itself, like a Wi-Fi network
  val devices = Devices()
  var problem by mutableStateOf<Problem?>(null)
    protected set
  open val problems get() = listOfNotNull(problem)
  var isOn by mutableStateOf<Boolean?>(null)  // What the switch shows. The dongle has none, and nor has a radio the app may not use yet
    protected set
  var isActive by mutableStateOf<Boolean?>(null)  // Only Bluetooth can choose between listening and asking
    protected set
  var tuned by mutableStateOf("")  // Where the dongle listens right now
    protected set
  var playing by mutableStateOf<Station?>(null)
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
  private val location = context.getSystemService(LocationManager::class.java)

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

  fun flip() {
    activity?.startActivity(Intent(switchPlace()))
  }

  open fun heard() = devices.all()

  // The groups to show, given the ones with something in them, strongest first.
  open fun order(found: Set<String>): Collection<String> = found

  open fun toggle(group: String) {
    unfolded = if (group in unfolded) unfolded - group else unfolded + group
  }

  // A device alone in its group takes that along, so it stays in sight when others turn up.
  fun open(device: Device, isAlone: Boolean) {
    playing = null
    opened = if (opened == device.id) "" else device.id
    if (isAlone && (device.group in unfolded) != (opened == device.id)) toggle(device.group)
  }

  fun toggleNew() {
    known = if (known == null) heard().map { it.id }.toSet() else null
  }

  open fun toggleActive() {}

  fun play(station: Station) {
    playing = if (playing == station) null else station
  }

  // Looks for what is in the way of hearing anything.
  protected fun isReady(isOn: Boolean): Boolean {
    val isAllowed = permissions.all { context.checkSelfPermission(it) == PERMISSION_GRANTED }
    val app = Uri.fromParts("package", context.packageName, null)
    this.isOn = isOn.takeIf { isAllowed }
    problem = when {
      !isAllowed -> problem("$name needs your permission", "Allow", Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
      !isOn -> Problem("$name is off")
      ACCESS_FINE_LOCATION in permissions && !location.isLocationEnabled ->
        problem("Android needs location on for this", "Turn on", Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
      else -> null
    }
    return problem == null
  }

  private fun problem(text: String, button: String, settings: Intent) = Problem(text, button) { activity?.startActivity(settings) }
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
