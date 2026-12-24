package detector.app

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import detector.*
import java.util.concurrent.ConcurrentLinkedQueue

const val FORGET_MILLIS = 60_000L
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute
const val TURN_OFF = "android.bluetooth.adapter.action.REQUEST_DISABLE"  // Android answers to it, but only names the one to turn it on
val BLUETOOTH_ICONS = mapOf(TRACKERS to R.drawable.place, GADGETS to R.drawable.glasses, DRONES to R.drawable.drone,
  AUDIO to R.drawable.headphones, COMPUTERS to R.drawable.computer, BEACONS to R.drawable.beacon)

// Hears what nearby devices broadcast. It never connects to them: that permission is only there because Android wants it before
// it lets an app ask to turn Bluetooth on. And it sends nothing at all unless told to scan actively. Then it asks each device
// for the rest of what it has to say, which is often its name.
class BluetoothSource(context: Context, private val makers: Makers) :
  Source(context, "Bluetooth", R.drawable.bluetooth, "dBm", LOCATION + BLUETOOTH_SCAN + BLUETOOTH_CONNECT, BLUETOOTH_ICONS) {
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val heard = ConcurrentLinkedQueue<ScanResult>()
  private val adverts = Recent<String, Advert>(DEVICES_KEPT)
  @Volatile private var restartAt = 0L

  init {
    isActive = false
  }

  private val ears = object : ScanCallback() {
    override fun onScanResult(type: Int, result: ScanResult) {
      heard.add(result)
    }

    override fun onScanFailed(error: Int) {
      restartAt = clock() + FAILED_MILLIS
    }
  }

  override fun switchPlace() = if (isOn == true) TURN_OFF else BluetoothAdapter.ACTION_REQUEST_ENABLE

  override fun order(found: Set<String>) = BLUETOOTH_GROUPS.filter { it in found }

  override fun toggleActive() {
    isActive = isActive != true
    restartAt = 0
  }

  override fun listen() {
    while (true) hear(heard.poll() ?: break)
    devices.forgetBefore(clock() - FORGET_MILLIS)
    if (!isReady(adapter?.isEnabled == true)) {
      restartAt = 0
      return
    }
    if (clock() < restartAt) return
    restartAt = clock() + RESTART_MILLIS
    val type = if (isActive == true) ScanSettings.SCAN_TYPE_ACTIVE else ScanSettings.SCAN_TYPE_PASSIVE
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
    devices.hear(found.group, Sighting(address, advert.name.ifEmpty { found.name }, address, result.rssi, found.facts + mapOf(
      "Type" to if (advert.name == "") null else found.name,
      "Maker" to (found.facts["Maker"] ?: if (isPermanent) makers.of(address) else null),
      "Address" to if (isPermanent) "Permanent" else if (address[0] in "CDEF") "Randomized static" else "Randomized continually",
      "Connectable" to if (result.isConnectable) "Yes" else "No")))
  }
}
