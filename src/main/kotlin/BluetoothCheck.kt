package nl.valdetect

import android.bluetooth.*
import android.content.*
import android.os.*
import androidx.compose.runtime.*
import java.util.UUID

const val ANSWER_MILLIS = 15_000L   // How long a device gets to answer
const val PAIRING_MILLIS = 60_000L  // Longer, as someone may have to type a code

private const val NO_CODE = 3  // What Android calls the way of pairing where you only have to agree, but does not name for apps
private const val WRITABLE = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
private val METHODS = mapOf(
  BluetoothDevice.PAIRING_ALGORITHM_LE_LEGACY to "Legacy", BluetoothDevice.PAIRING_ALGORITHM_BREDR_LEGACY to "Legacy",
  BluetoothDevice.PAIRING_ALGORITHM_BREDR_SSP to "Secure Simple Pairing", BluetoothDevice.PAIRING_ALGORITHM_SC to "Secure Connections")
private val CIPHERS = mapOf(BluetoothDevice.ENCRYPTION_ALGORITHM_E0 to "E0", BluetoothDevice.ENCRYPTION_ALGORITHM_AES to "AES")
private val TRANSPORTS = listOf(BluetoothDevice.TRANSPORT_LE, BluetoothDevice.TRANSPORT_BREDR)

// Connects to one device at a time, and only when told to. It asks which services there are, or tries to pair. It never reads or changes
// anything on the device. Everything here happens on the main thread.
class BluetoothCheck(private val context: Context, private val report: (address: String, facts: Map<String, String>) -> Unit) {
  var status by mutableStateOf<String?>(null)  // What it is busy with
    private set
  val pairings = BluetoothPairings(context)
  private val main = Handler(Looper.getMainLooper())
  private val timer = Handler(Looper.getMainLooper())
  private val steps = ArrayDeque<() -> Unit>()
  private val services = mutableSetOf<UUID>()
  private val facts = mutableMapOf<String, String>()
  private var device: BluetoothDevice? = null
  private var link: BluetoothGatt? = null

  private val lowEnergy = object : BluetoothGattCallback() {
    override fun onConnectionStateChange(gatt: BluetoothGatt, error: Int, state: Int) {
      if (gatt != link) return
      if (state != BluetoothProfile.STATE_CONNECTED || !gatt.discoverServices()) next()
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, error: Int) {
      if (gatt != link) return
      if (error == BluetoothGatt.GATT_SUCCESS) {
        val values = gatt.services.flatMap { it.characteristics }.map { it.properties }
        heard(gatt.services.map { it.uuid })
        facts["Values to read"] = "${values.count { it and BluetoothGattCharacteristic.PROPERTY_READ != 0 }}"
        facts["Values to write"] = "${values.count { it and WRITABLE != 0 }}"
      }
      next()
    }
  }

  private val answers = object : BroadcastReceiver() {
    override fun onReceive(context: Context, answer: Intent) {
      val from = answer.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
      if (from == null || from.address != device?.address) return
      if (answer.action == BluetoothDevice.ACTION_UUID) return hearClassic(answer)
      val before = answer.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
      if (before != BluetoothDevice.BOND_BONDING) return  // Such as the end of an earlier pairing
      val now = answer.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
      if (now == BluetoothDevice.BOND_BONDED) paired(from) else end("Pairing" to "Refused or cancelled")
    }
  }

  fun listServices(device: BluetoothDevice, type: String?) {
    if (!begin(device, "Asking for its services", BluetoothDevice.ACTION_UUID)) return
    if (type != "Classic") steps += { link = device.connectGatt(context, false, lowEnergy, BluetoothDevice.TRANSPORT_LE,
      BluetoothDevice.PHY_LE_1M_MASK, main) }
    if (type != "LE") steps += { if (!device.fetchUuids(BluetoothDevice.TRANSPORT_BREDR)) next() }
    next()
  }

  // Android itself asks whether the app may use the device, and for the code if there is one.
  fun pair(device: BluetoothDevice, type: String?, show: (IntentSender) -> Unit) {
    if (!begin(device, "Pairing", BluetoothDevice.ACTION_BOND_STATE_CHANGED)) return
    timer.postDelayed({ end("Pairing" to "No answer") }, PAIRING_MILLIS)
    if (device.bondState == BluetoothDevice.BOND_BONDED) return paired(device)
    pairings.link(device.address, type, show) { problem ->
      if (this.device != device) return@link  // Too late
      if (problem != null) end("Pairing" to problem) else if (!device.createBond()) end("Pairing" to "Did not start")
    }
  }

  private fun begin(device: BluetoothDevice, status: String, action: String): Boolean {
    if (this.status != null) return false
    this.status = status
    this.device = device
    context.registerReceiver(answers, IntentFilter(action))
    return true
  }

  private fun next() {
    timer.removeCallbacksAndMessages(null)
    hangUp()
    val step = steps.removeFirstOrNull() ?: return end("Connection" to if ("Services" in facts) "Works" else "No answer")
    timer.postDelayed(::next, ANSWER_MILLIS)
    step()
  }

  private fun hearClassic(answer: Intent) {
    // Without an answer in time there is no list
    val found = answer.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID, ParcelUuid::class.java) ?: return next()
    heard(found.map { it.uuid })
    next()
  }

  private fun heard(found: List<UUID>) {
    services += found
    facts["Services"] = describe(services)
  }

  private fun paired(device: BluetoothDevice) {
    val bonds = TRANSPORTS.mapNotNull { device.getBondStatus(it) }
    val needsNoCode = bonds.any { it.pairingVariant == NO_CODE }
    facts["Pairing"] = if (bonds.isEmpty()) "Works" else if (needsNoCode) "Works without a code" else "Works with a code"
    bonds.firstNotNullOfOrNull { METHODS[it.pairingAlgorithm] }?.let { facts["Pairing method"] = it }
    TRANSPORTS.firstNotNullOfOrNull { device.getEncryptionStatus(it) }?.let {
      facts["Encryption"] = "${CIPHERS[it.algorithm] ?: "Unknown"}, ${8 * it.keySize} bits"
    }
    end()
  }

  private fun end(vararg last: Pair<String, String>) {
    timer.removeCallbacksAndMessages(null)
    context.unregisterReceiver(answers)
    hangUp()
    device?.let { report(it.address, facts + last) }
    pairings.undo()
    device = null
    services.clear()
    facts.clear()
    status = null
  }

  private fun hangUp() {
    val link = link ?: return
    this.link = null
    link.disconnect()
    link.close()
  }
}
