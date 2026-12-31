package nl.valdetect

import android.bluetooth.*
import android.bluetooth.le.ScanFilter
import android.companion.*
import android.content.*
import androidx.compose.runtime.*

// The pairings the app made, which should not outlive it. Android only lets an app undo those with devices that are linked to it, and
// asks the user before it links one. It keeps the list of links itself, so what is left after a crash can still be undone later.
class BluetoothPairings(private val context: Context) {
  var made by mutableStateOf(emptySet<String>())  // The addresses, since the app started
    private set
  private val links = context.getSystemService(CompanionDeviceManager::class.java)
  private val adapter = context.getSystemService(BluetoothManager::class.java).adapter

  // Tells what went wrong, or null if the device is linked.
  fun link(address: String, type: String?, show: (IntentSender) -> Unit, done: (String?) -> Unit) {
    if (links.myAssociations.any { it.address == address }) return done(null)
    val filter = if (type == "Classic") BluetoothDeviceFilter.Builder().setAddress(address).build()
      else BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(address).build()).build()
    val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
    links.associate(request, context.mainExecutor, object : CompanionDeviceManager.Callback() {
      override fun onAssociationPending(question: IntentSender) = show(question)
      override fun onAssociationCreated(link: AssociationInfo) = done(null)
      override fun onFailure(message: CharSequence?) {}  // Comes along with the one below
      override fun onFailure(error: Int, message: CharSequence?) {
        done(if (error == CompanionDeviceManager.RESULT_DISCOVERY_TIMEOUT) "No answer" else "Refused or cancelled")
      }
    })
  }

  fun remember(address: String) {
    made += address
  }

  // Undoes one pairing, or all of them. With Bluetooth off that does not work, and then the link stays for the next time.
  fun undo(address: String? = null) {
    if (adapter?.isEnabled != true) return
    for (link in links.myAssociations) {
      if (address != null && link.address != address) continue
      val isUndone = links.removeBond(link.id) || adapter.bondedDevices.none { it.address == link.address }
      if (!isUndone) continue
      links.disassociate(link.id)
      made -= link.address
    }
  }

  private val AssociationInfo.address get() = deviceMacAddress.toString().uppercase()
}
