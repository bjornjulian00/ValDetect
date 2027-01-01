package nl.valdetect

import android.bluetooth.*
import android.bluetooth.le.ScanFilter
import android.companion.*
import android.content.*

// Undoes the pairings the app made, once it knows how they went. Android only lets an app undo those with devices that are linked to
// it, and asks the user before it links one. It keeps the list of links itself, so what is left after a crash can still be undone later.
class BluetoothPairings(private val context: Context) {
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

  // With Bluetooth off, or while still pairing, this does not work, and then the link stays for the next time.
  fun undo() {
    if (adapter?.isEnabled != true) return
    for (link in links.myAssociations) {
      val isUndone = links.removeBond(link.id) || adapter.getRemoteDevice(link.address).bondState == BluetoothDevice.BOND_NONE
      if (isUndone) links.disassociate(link.id)
    }
  }

  private val AssociationInfo.address get() = deviceMacAddress.toString().uppercase()
}
