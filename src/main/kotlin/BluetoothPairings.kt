package nl.valdetect

import android.app.*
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
    context.startService(Intent(context, PairingsService::class.java))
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
    restIfDone()
  }

  fun restIfDone() {
    if (made.isEmpty()) context.stopService(Intent(context, PairingsService::class.java))
  }

  private val AssociationInfo.address get() = deviceMacAddress.toString().uppercase()
}

// Runs as long as there are such pairings. Android kills an app at once when it is swiped away, but it tells a service like this first.
// And if it kills the app for another reason, it starts the service again without an intent.
class PairingsService : Service() {
  override fun onBind(intent: Intent) = null

  override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
    val channel = NotificationChannel("pairings", "Pairings", NotificationManager.IMPORTANCE_LOW)
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    startForeground(1, Notification.Builder(this, channel.id).setSmallIcon(R.drawable.emblem)
      .setContentTitle("Paired until you close ValDetect").build())
    if (intent == null) unpair()
    return START_STICKY
  }

  override fun onTaskRemoved(intent: Intent?) = unpair()

  private fun unpair() {
    for (source in (application as App).sources) source.end()
    stopSelf()
  }
}
