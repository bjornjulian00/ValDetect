package detector.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_SCAN
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import detector.Advert
import detector.BLUETOOTH_GROUPS
import detector.Devices
import detector.Sighting
import detector.clock
import detector.identify
import kotlin.concurrent.thread

const val FORGET_MILLIS = 60_000L
const val RESTART_MILLIS = 5 * 60_000L  // Android quietly slows down a scan that runs for ten minutes
const val FAILED_MILLIS = 10_000L       // And refuses one that starts more than five times in half a minute

// Hears what nearby devices broadcast. It never connects to or pairs with them.
class BluetoothSource(private val context: Context) : Source {
  override val name = "Bluetooth"
  override val groups = BLUETOOTH_GROUPS
  override val permissions = listOf(BLUETOOTH_SCAN, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
  override val devices = Devices()
  @Volatile override var lockedTo = ""
  @Volatile override var status = ""

  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
  private val location = context.getSystemService(LocationManager::class.java)
  private val makers by lazy { Makers(context) }
  @Volatile private var worker: Thread? = null
  @Volatile private var restartAt = 0L

  private val ears = object : ScanCallback() {
    override fun onScanResult(type: Int, result: ScanResult) {
      hear(result)
    }

    override fun onScanFailed(error: Int) {
      restartAt = clock() + FAILED_MILLIS
    }
  }

  override fun start() {
    val previous = worker
    worker = thread {
      previous?.join()
      restartAt = 0
      while (worker == Thread.currentThread()) {
        listen()
        Thread.sleep(RETRY_MILLIS)
      }
      if (missing() == "") adapter.bluetoothLeScanner?.stopScan(ears)
    }
  }

  override fun stop() {
    worker = null
  }

  private fun listen() {
    status = missing()
    if (status != "") {
      restartAt = 0
      return
    }
    status = "Listening, ${devices.all().size} devices nearby"
    if (lockedTo == "") devices.forgetBefore(clock() - FORGET_MILLIS)
    if (clock() < restartAt) return
    restartAt = clock() + RESTART_MILLIS
    val scanner = adapter.bluetoothLeScanner ?: return
    scanner.stopScan(ears)
    val everything = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setLegacy(false).build()
    scanner.startScan(null, everything, ears)
  }

  private fun missing(): String {
    if (adapter == null) return "This phone has no Bluetooth"
    if (context.checkSelfPermission(BLUETOOTH_SCAN) != PERMISSION_GRANTED) return "Allow the app to find nearby devices"
    if (context.checkSelfPermission(ACCESS_FINE_LOCATION) != PERMISSION_GRANTED) return "Allow the app to use your precise location"
    if (!adapter.isEnabled) return "Turn on Bluetooth"
    if (!location.isLocationEnabled) return "Turn on location, or Android hides the results"
    return ""
  }

  private fun hear(result: ScanResult) {
    val advert = Advert(result.scanRecord?.bytes ?: return)
    val found = identify(advert)
    if (lockedTo != "" && found.group != lockedTo) return
    val address = result.device.address
    val sighting = Sighting(address, advert.name.ifEmpty { found.name }, address, result.rssi)
    if (advert.name != "") sighting.facts["Kind"] = found.name
    sighting.facts += found.facts
    val permanent = result.device.addressType == BluetoothDevice.ADDRESS_TYPE_PUBLIC
    if (permanent) sighting.facts.putIfAbsent("Maker", makers.of(address))
    sighting.facts["Address"] = when {
      permanent -> "Permanent"
      address[0] in "CDEF" -> "Made up, but stays the same"
      else -> "Changes to avoid tracking"
    }
    sighting.facts["Accepts connections"] = if (result.isConnectable) "Yes" else "No"
    devices.hear(found.group, sighting)
  }
}
