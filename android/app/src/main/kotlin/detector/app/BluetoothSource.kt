package detector.app

import android.Manifest.permission.BLUETOOTH_SCAN
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.provider.Settings
import detector.*
import java.util.concurrent.ConcurrentLinkedQueue

const val FORGET_MILLIS = 60_000L
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute

// Hears what nearby devices broadcast. It never connects to them, and sends nothing at all unless told to go active: then
// it asks each device it hears for the rest of what it has to say, which is often its name.
class BluetoothSource(context: Context, private val makers: Makers) :
  Source(context, "Bluetooth", R.drawable.bluetooth, "dBm", LOCATION + BLUETOOTH_SCAN) {
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val heard = ConcurrentLinkedQueue<ScanResult>()
  private val adverts = Recent<String, Advert>(DEVICES_KEPT)
  @Volatile private var isActive = false
  @Volatile private var restartAt = 0L

  private val ears = object : ScanCallback() {
    override fun onScanResult(type: Int, result: ScanResult) {
      heard.add(result)
    }

    override fun onScanFailed(error: Int) {
      restartAt = clock() + FAILED_MILLIS
    }
  }

  override fun order(found: Set<String>) = BLUETOOTH_GROUPS.filter { it in found }

  override fun listen() {
    while (true) hear(heard.poll() ?: break)
    devices.forgetBefore(clock() - FORGET_MILLIS)
    if (!isReady(adapter?.isEnabled == true, Settings.ACTION_BLUETOOTH_SETTINGS)) {
      restartAt = 0
      return
    }
    status = "${if (isActive) "Active" else "Passive"}, ${counted(devices.all().size, "device")}"
    action = Action(if (isActive) "Go passive" else "Go active") {
      isActive = !isActive
      restartAt = 0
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
    devices.hear(found.group, Sighting(address, advert.name.ifEmpty { found.name }, address, result.rssi, found.facts + mapOf(
      "Type" to if (advert.name == "") null else found.name,
      "Maker" to (found.facts["Maker"] ?: if (isPermanent) makers.of(address) else null),
      "Address" to if (isPermanent) "Permanent" else if (address[0] in "CDEF") "Randomized static" else "Randomized continually",
      "Connectable" to if (result.isConnectable) "Yes" else "No")))
  }
}
