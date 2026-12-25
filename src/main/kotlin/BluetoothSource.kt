package nl.valdetect

import android.Manifest.permission.*
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import androidx.compose.runtime.*
import java.util.concurrent.ConcurrentLinkedQueue

const val FORGET_MILLIS = 60_000L
const val SEARCH_MILLIS = 30_000L       // From one search for older Bluetooth to the next
const val QUIET_MILLIS = 20_000L        // And without one, as after 12 seconds Android starts to ask devices for their names
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute
const val TURN_OFF = "android.bluetooth.adapter.action.REQUEST_DISABLE"  // Android answers to it, but only names the one to turn it on

// The groups, from what deserves a closer look to what does not.
val BLUETOOTH_ICONS = mapOf(HACKING to R.drawable.bug, TRACKERS to R.drawable.place, CAMERAS to R.drawable.camera,
  DRONES to R.drawable.drone, AUDIO to R.drawable.headphones, WEARABLES to R.drawable.watch, APPLE to R.drawable.phone,
  ANDROID to R.drawable.android, COMPUTERS to R.drawable.laptop, PERIPHERALS to R.drawable.keyboard, HOME to R.drawable.home,
  VEHICLES to R.drawable.car, BEACONS to R.drawable.beacon, OTHERS to R.drawable.bluetooth)

// Hears what nearby devices broadcast. It never connects to them: that permission is only there because Android wants it before
// it lets an app ask to turn Bluetooth on. And it sends nothing at all unless told to scan actively. Then it asks each device
// for the rest of what it has to say, which is often its name. It also calls out for devices with the older kind of Bluetooth, and
// those in pairing mode answer. It never asks those for a name they left out, as that would give away the phone's own address.
class BluetoothSource(context: Context, private val makers: Makers) :
  Source(context, "Bluetooth", R.drawable.bluetooth, "dBm", LOCATION + BLUETOOTH_SCAN + BLUETOOTH_CONNECT, icons = BLUETOOTH_ICONS) {
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val heard = ConcurrentLinkedQueue<() -> Unit>()  // For the thread of this tab
  private val adverts = Recent<String, Advert>(DEVICES_KEPT)
  @Volatile private var restartAt = 0L
  private var isActive by mutableStateOf(false)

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

  override fun start(activity: Activity) {
    context.registerReceiver(answers, IntentFilter(BluetoothDevice.ACTION_FOUND))
    super.start(activity)
  }

  override fun stop() {
    super.stop()
    context.unregisterReceiver(answers)
  }

  override fun switchPlace() = if (isOn == true) TURN_OFF else BluetoothAdapter.ACTION_REQUEST_ENABLE

  override val switches get() = if (isOn == null) emptyList() else super.switches + Toggle("Active scanning", isActive) {
    isActive = !isActive
    restartAt = 0
  }

  override fun order(found: Set<String>) = BLUETOOTH_ICONS.keys.filter { it in found }

  override fun listen() {
    while (true) (heard.poll() ?: break)()
    devices.forgetBefore(clock() - FORGET_MILLIS)
    if (!isReady(adapter?.isEnabled == true)) {
      restartAt = 0
      return
    }
    if (adapter.isDiscovering && clock() > restartAt - QUIET_MILLIS) adapter.cancelDiscovery()
    if (clock() < restartAt) return
    restartAt = clock() + if (isActive) SEARCH_MILLIS else RESTART_MILLIS
    val type = if (isActive) ScanSettings.SCAN_TYPE_ACTIVE else ScanSettings.SCAN_TYPE_PASSIVE
    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setScanType(type).setLegacy(false).build()
    withScanner {
      it.stopScan(ears)
      it.startScan(null, settings, ears)
    }
    if (isActive) adapter.startDiscovery()
  }

  override fun rest() {
    withScanner { it.stopScan(ears) }
    if (isOn == true) adapter.cancelDiscovery()
    heard.clear()
    restartAt = 0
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
    hear(result.device, advert, result.rssi, if (result.isConnectable) "Yes" else "No")
  }

  private fun hear(answer: Intent) {
    val device = answer.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
    val kind = answer.getParcelableExtra(BluetoothDevice.EXTRA_CLASS, BluetoothClass::class.java)?.deviceClass ?: 0
    val type = answer.getIntExtra(BluetoothDevice.EXTRA_DISCOVERY_RESULT_TYPE, device.type)
    if (type == BluetoothDevice.DEVICE_TYPE_LE) return  // Comes in as a broadcast already
    val advert = advertOf(device).add(answer.getStringExtra(BluetoothDevice.EXTRA_NAME), kind, clock())
    hear(device, advert, answer.getShortExtra(BluetoothDevice.EXTRA_RSSI, WEAKEST.toShort()).toInt())
  }

  private fun advertOf(device: BluetoothDevice) = adverts.getOrPut(device.address) { Advert() }

  private fun hear(device: BluetoothDevice, advert: Advert, level: Int, isConnectable: String? = null) {
    val address = device.address
    val isPermanent = device.addressType == BluetoothDevice.ADDRESS_TYPE_PUBLIC
    val maker = if (isPermanent) makers.of(address) else null
    val found = identify(advert, maker)
    devices.hear(found.group, Sighting(address, advert.name.ifEmpty { found.name }, level, found.facts + pairingOf(advert) + mapOf(
      "Recognized as" to found.name.takeIf { advert.name != "" && it != "Unknown device" },
      "Maker" to maker,
      "Address" to address,
      "Address type" to if (isPermanent) "Permanent" else if (address[0] in "CDEF") "Randomized static" else "Randomized continually",
      "Connectable" to isConnectable)))
  }

  // Older Bluetooth only answers in pairing mode, so that is over once it stops doing so.
  private fun pairingOf(advert: Advert): Map<String, String?> {
    val answeredAt = advert.answeredAt ?: return emptyMap()
    return mapOf("Type" to "Classic", "Pairing mode" to if (clock() - answeredAt < FORGET_MILLIS) "On" else "Off")
  }
}
