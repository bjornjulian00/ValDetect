package nl.valdetect

import android.Manifest.permission.*
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.*
import java.util.concurrent.ConcurrentLinkedQueue

const val FORGET_MILLIS = 60_000L
const val SEARCH_MILLIS = 30_000L       // From one search for older Bluetooth to the next
const val QUIET_MILLIS = 20_000L        // And without one, as after 12 seconds Android starts to ask devices for their names
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute
const val NO_LEVEL: Short = -100        // For an answer that comes without its strength
const val TURN_OFF = "android.bluetooth.adapter.action.REQUEST_DISABLE"  // Android answers to it, but only names the one to turn it on

private val TYPES = mapOf(BluetoothDevice.DEVICE_TYPE_CLASSIC to "Classic", BluetoothDevice.DEVICE_TYPE_DUAL to "Dual mode")
private val ABILITIES = mapOf(BluetoothClass.Service.NETWORKING to "Networking", BluetoothClass.Service.OBJECT_TRANSFER to "File transfer",
  BluetoothClass.Service.CAPTURE to "Recording", BluetoothClass.Service.TELEPHONY to "Phone calls", BluetoothClass.Service.AUDIO to "Audio",
  BluetoothClass.Service.RENDER to "Playing or printing", BluetoothClass.Service.POSITIONING to "Location",
  BluetoothClass.Service.INFORMATION to "Information")
private val PERMISSIONS = arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, BLUETOOTH_SCAN, BLUETOOTH_CONNECT)

// Hears what nearby devices broadcast. It only connects to one when its page is told to, which BluetoothCheck does.
// And it sends nothing at all unless told to scan actively. Then it asks each device
// for the rest of what it has to say, which is often its name. It also calls out for devices with the older kind of Bluetooth, and
// those in pairing mode answer. It never asks those for a name they left out, as that would give away the phone's own address.
class BluetoothSource(private val context: Context) : Source("Bluetooth", "dBm", BLUETOOTH_GROUPS, Order.STRENGTH) {
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val location = context.getSystemService(LocationManager::class.java)
  private val makers = Makers(context)
  private val heard = ConcurrentLinkedQueue<() -> Unit>()  // For the thread of this tab
  private val adverts = Recent<String, Advert>(DEVICES_KEPT)
  private val check = BluetoothCheck(context) { address, facts -> devices.learn(address, facts) }
  @Volatile private var restartAt = 0L
  private var isTidy = false
  private var isOn by mutableStateOf<Boolean?>(null)  // Null as long as the app may not use Bluetooth
  private var isActive by mutableStateOf(false)
  private var problem by mutableStateOf<Note?>(null)  // What is in the way of hearing anything

  private val ears = object : ScanCallback() {
    override fun onScanResult(type: Int, result: ScanResult) {
      heard.add { hear(result) }
    }

    override fun onScanFailed(error: Int) {
      restartAt = clock() + FAILED_MILLIS
    }
  }

  private val answers = object : BroadcastReceiver() {
    override fun onReceive(context: Context, answer: Intent) {
      heard.add { hear(answer) }
    }
  }

  override val notes get() = listOfNotNull(problem)

  override val switches get() = isOn?.let { isOn ->
    listOf(
      Toggle("Bluetooth", isOn) { go(Intent(if (isOn) TURN_OFF else BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
      Toggle("Active scanning", isActive) {
        isActive = !isActive
        restartAt = 0
      })
  }.orEmpty()

  override val busyWith get() = check.status

  override fun actionsFor(device: Device): List<Action> {
    if (isOn != true || device.facts["Connectable"] == "No") return emptyList()
    // Android does so by itself for older Bluetooth
    val pairingHint = if (device.facts["Type"] == "LE") "" else "Android may ask to pair too. Cancel that, or it stays paired. "
    return listOfNotNull(
      Action("List services", "This connects to it for a moment, which shows it this phone's own address. " + pairingHint +
        "Only do this with devices you may test.") { connectTo(device) { check.listServices(it, device.facts["Type"]) } },
      Action("Try pairing", "This really pairs this phone with it, if it lets you, until you close the app. It can interrupt what the " +
        "device is doing, and a speaker or headset may start to play this phone's sound. Only do this with devices you may test.") {
        connectTo(device) { check.pair(it, device.facts["Type"], ::ask) }
      },
      Action("Unpair now") { check.pairings.undo(device.id) }.takeIf { device.id in check.pairings.made })
  }

  private fun connectTo(device: Device, use: (BluetoothDevice) -> Unit) {
    adapter.cancelDiscovery()  // Connecting hardly works during a search
    val isPermanent = device.facts["Address type"] == "Permanent"
    val type = if (isPermanent) BluetoothDevice.ADDRESS_TYPE_PUBLIC else BluetoothDevice.ADDRESS_TYPE_RANDOM
    use(if (device.facts["Type"] == "Classic") adapter.getRemoteDevice(device.id) else adapter.getRemoteLeDevice(device.id, type))
  }

  private fun ask(question: IntentSender) {
    activity?.startIntentSenderForResult(question, 0, null, 0, 0, 0)
  }

  private fun go(place: Intent) {
    activity?.startActivity(place)
  }

  override fun start(activity: Activity) {
    if (!isAllowed()) activity.requestPermissions(PERMISSIONS, 0)
    context.registerReceiver(answers, IntentFilter(BluetoothDevice.ACTION_FOUND))
    super.start(activity)
  }

  override fun stop() {
    super.stop()
    context.unregisterReceiver(answers)
  }

  override fun end() {
    if (isAllowed()) check.pairings.undo()
  }

  override fun listen() {
    while (true) (heard.poll() ?: break)()
    devices.forgetBefore(clock() - FORGET_MILLIS, except = opened)
    if (!isReady()) {
      restartAt = 0
      return
    }
    if (!isTidy) check.pairings.undo()  // What is left if the app was killed the last time
    isTidy = true
    if (adapter.isDiscovering && clock() > restartAt - QUIET_MILLIS) adapter.cancelDiscovery()
    if (clock() < restartAt) return
    restartAt = clock() + if (isActive) SEARCH_MILLIS else RESTART_MILLIS
    val type = if (isActive) ScanSettings.SCAN_TYPE_ACTIVE else ScanSettings.SCAN_TYPE_PASSIVE
    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setScanType(type).setLegacy(false).build()
    withScanner {
      it.stopScan(ears)
      it.startScan(null, settings, ears)
    }
    if (isActive && busyWith == null) adapter.startDiscovery()
  }

  override fun rest() {
    withScanner { it.stopScan(ears) }
    if (isOn == true) adapter.cancelDiscovery()
    heard.clear()
    restartAt = 0
  }

  private fun isAllowed() = PERMISSIONS.all { context.checkSelfPermission(it) == PERMISSION_GRANTED }

  // That Bluetooth is off already shows at its switch.
  private fun isReady(): Boolean {
    val isAllowed = isAllowed()
    val isOn = adapter?.isEnabled == true
    this.isOn = isOn.takeIf { isAllowed }
    problem = when {
      !isAllowed -> Note("Bluetooth needs your permission", "Allow") {
        go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
      }
      isOn && !location.isLocationEnabled -> Note("Android needs location on for this", "Turn on") {
        go(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
      }
      else -> null
    }
    return isOn && problem == null
  }

  private fun withScanner(use: (BluetoothLeScanner) -> Unit) {
    try {
      adapter?.bluetoothLeScanner?.let(use)
    } catch (off: IllegalStateException) {
      restartAt = 0  // Turned off just now
    }
  }

  private fun hear(result: ScanResult) {
    val advert = advertOf(result.device).add(result.scanRecord?.bytes ?: return)
    hear(result.device, result.device.type, advert, result.rssi, if (result.isConnectable) "Yes" else "No")
  }

  private fun hear(answer: Intent) {
    val device = answer.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
    val kind = answer.getParcelableExtra(BluetoothDevice.EXTRA_CLASS, BluetoothClass::class.java)
    val abilities = ABILITIES.filterKeys { kind?.hasService(it) == true }.values.toList()
    val type = answer.getIntExtra(BluetoothDevice.EXTRA_DISCOVERY_RESULT_TYPE, device.type)
    if (type == BluetoothDevice.DEVICE_TYPE_LE) return  // Comes in as a broadcast already
    val advert = advertOf(device).add(answer.getStringExtra(BluetoothDevice.EXTRA_NAME), kind?.deviceClass ?: 0, clock(), abilities)
    hear(device, type, advert, answer.getShortExtra(BluetoothDevice.EXTRA_RSSI, NO_LEVEL).toInt())
  }

  private fun advertOf(device: BluetoothDevice) = adverts.getOrPut(device.address) { Advert() }

  private fun hear(device: BluetoothDevice, type: Int, advert: Advert, level: Int, isConnectable: String? = null) {
    val address = device.address
    val isPermanent = device.addressType == BluetoothDevice.ADDRESS_TYPE_PUBLIC
    val maker = if (isPermanent) makers.of(address) else null
    val found = identify(advert, maker)
    // Older Bluetooth only answers in pairing mode, so that is over once it stops doing so
    val isPairing = advert.answeredAt?.let { clock() - it < FORGET_MILLIS || advert.isPairing == true } ?: advert.isPairing
    val facts = mapOf("Pairing mode" to isPairing?.let { if (it) "On" else "Off" }) + found.facts + mapOf(
      "Offers" to advert.offers.joinToString(", "),
      "Recognized as" to found.name.takeIf { advert.name != "" && it != "Unknown device" },
      "Maker" to maker,
      "Type" to TYPES.getOrDefault(type, "LE"),
      "Address" to address,
      "Address type" to if (isPermanent) "Permanent" else if (address[0] in "CDEF") "Randomized static" else "Randomized continually",
      "Connectable" to isConnectable)
    devices.hear(found.group, Sighting(address, advert.name.ifEmpty { found.name }, level, facts))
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
