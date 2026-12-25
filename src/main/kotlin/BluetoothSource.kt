package nl.valdetect

import android.Manifest.permission.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import androidx.compose.runtime.*
import java.util.concurrent.ConcurrentLinkedQueue

const val FORGET_MILLIS = 60_000L
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute
const val TURN_OFF = "android.bluetooth.adapter.action.REQUEST_DISABLE"  // Android answers to it, but only names the one to turn it on

// The groups, from what deserves a closer look to what does not.
val BLUETOOTH_ICONS = mapOf(HACKING to R.drawable.bug, TRACKERS to R.drawable.place, CAMERAS to R.drawable.camera,
  DRONES to R.drawable.drone, AUDIO to R.drawable.headphones, WEARABLES to R.drawable.watch, APPLE to R.drawable.phone,
  ANDROID to R.drawable.android, WINDOWS to R.drawable.laptop, PERIPHERALS to R.drawable.keyboard, HOME to R.drawable.home,
  VEHICLES to R.drawable.car, BEACONS to R.drawable.beacon, OTHERS to R.drawable.bluetooth)

// Hears what nearby devices broadcast. It never connects to them: that permission is only there because Android wants it before
// it lets an app ask to turn Bluetooth on. And it sends nothing at all unless told to scan actively. Then it asks each device
// for the rest of what it has to say, which is often its name.
class BluetoothSource(context: Context, private val makers: Makers) :
  Source(context, "Bluetooth", R.drawable.bluetooth, "dBm", LOCATION + BLUETOOTH_SCAN + BLUETOOTH_CONNECT, icons = BLUETOOTH_ICONS) {
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val heard = ConcurrentLinkedQueue<ScanResult>()
  private val adverts = Recent<String, Advert>(DEVICES_KEPT)
  @Volatile private var restartAt = 0L
  private var isActive by mutableStateOf(false)

  private val ears = object : ScanCallback() {
    override fun onScanResult(type: Int, result: ScanResult) {
      heard.add(result)
    }

    override fun onScanFailed(error: Int) {
      restartAt = clock() + FAILED_MILLIS
    }
  }

  override fun switchPlace() = if (isOn == true) TURN_OFF else BluetoothAdapter.ACTION_REQUEST_ENABLE

  override val switches get() = if (isOn == null) emptyList() else super.switches + Toggle("Active scanning", isActive) {
    isActive = !isActive
    restartAt = 0
  }

  override fun order(found: Set<String>) = BLUETOOTH_ICONS.keys.filter { it in found }

  override fun listen() {
    while (true) hear(heard.poll() ?: break)
    devices.forgetBefore(clock() - FORGET_MILLIS)
    if (!isReady(adapter?.isEnabled == true)) {
      restartAt = 0
      return
    }
    if (clock() < restartAt) return
    restartAt = clock() + RESTART_MILLIS
    val type = if (isActive) ScanSettings.SCAN_TYPE_ACTIVE else ScanSettings.SCAN_TYPE_PASSIVE
    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setScanType(type).setLegacy(false).build()
    withScanner {
      it.stopScan(ears)
      it.startScan(null, settings, ears)
    }
  }

  override fun rest() {
    withScanner { it.stopScan(ears) }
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
    val address = result.device.address
    val advert = adverts.getOrPut(address) { Advert() }.add(result.scanRecord?.bytes ?: return)
    val found = identify(advert)
    val isPermanent = result.device.addressType == BluetoothDevice.ADDRESS_TYPE_PUBLIC
    devices.hear(found.group, Sighting(address, advert.name.ifEmpty { found.name }, result.rssi, found.facts + mapOf(
      "Recognized as" to found.name.takeIf { advert.name != "" && it != "Unknown device" },
      "Maker" to if (isPermanent) makers.of(address) else null,
      "Address" to address,
      "Address type" to if (isPermanent) "Permanent" else if (address[0] in "CDEF") "Randomized static" else "Randomized continually",
      "Connectable" to if (result.isConnectable) "Yes" else "No")))
  }
}
