package nl.valdetect

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.telephony.*
import android.telephony.CellInfo.UNAVAILABLE
import android.telephony.CellInfo.UNAVAILABLE_LONG

const val MODEM_MILLIS = 15_000L  // Android asks the modem again after 2 seconds, or 10 on Wi-Fi
const val ALL_TONES = 30          // dB. Of 4G and 5G a phone measures one of about a thousand tones, not all of them together
const val STEP_METRES = 78        // How much further away a mast is for each step in the timing of 4G

// Masts, by the phone's own modem and by the dongle. Android tells an app nothing about networks that the phone has no SIM card for,
// so the dongle looks for those. What both of them hear is shown once, the way the modem tells it.
class CellularSource(context: Context) : RadioSource(context, "Cellular", R.drawable.tower, CELLULAR) {
  private val modem = ModemSource(context)
  override val withoutDongle = "Connect the dongle for other networks"
  override val problems get() = modem.problems + super.problems

  override fun heard() = (modem.heard() + super.heard()).distinctBy { it.id }

  // Empty groups are only there to point the dongle at.
  override fun order(found: Set<String>) = super.order(found).filter { it in found || problem == null }

  override fun start(activity: Activity) {
    super.start(activity)
    modem.start(activity)
  }

  override fun stop() {
    super.stop()
    modem.stop()
  }
}

// The mast that the phone is on, and those around it that it could change to.
class ModemSource(context: Context) : Source(context, "Cellular", R.drawable.tower, "dB", LOCATION) {
  private val phone = context.getSystemService(TelephonyManager::class.java)
  private val hasModem = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS)

  private val answer = object : TelephonyManager.CellInfoCallback() {
    override fun onCellInfo(cells: List<CellInfo>) = cells.forEach(::hear)
  }

  override fun listen() {
    devices.forgetBefore(clock() - MODEM_MILLIS)
    val isOn = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 0
    if (!hasModem || !isReady(isOn)) return
    for (slot in 0 until phone.activeModemCount) {
      phone.createForSubscriptionId(SubscriptionManager.getSubscriptionId(slot)).requestCellInfoUpdate(Runnable::run, answer)
    }
  }

  private fun hear(cell: CellInfo) = when (val id = cell.cellIdentity) {
    is CellIdentityNr -> hear(cell, "5G", id.pci, hzOf5G(id.nrarfcn), id.mccString, id.mncString, id.tac, id.nci)
    is CellIdentityLte -> hear(cell, "4G", id.pci, hzOf4G(id.earfcn), id.mccString, id.mncString, id.tac, id.ci.toLong())
    is CellIdentityWcdma -> hear(cell, "3G", id.psc, hzOf3G(id.uarfcn), id.mccString, id.mncString, id.lac, id.cid.toLong())
    is CellIdentityGsm -> hear(cell, "2G", id.arfcn, hzOf2G(id.arfcn), id.mccString, id.mncString, id.lac, id.cid.toLong())
    else -> Unit
  }

  // Of masts that the phone is not on, the modem often only knows the number, the channel and the strength.
  private fun hear(cell: CellInfo, group: String, number: Int, hz: Long?, country: String?, network: String?, area: Int, id: Long) {
    val dbm = cell.cellSignalStrength.dbm
    if (number == UNAVAILABLE || dbm == UNAVAILABLE) return
    val isOneTone = group == "4G" || group == "5G"
    val steps = (cell as? CellInfoLte)?.cellSignalStrength?.timingAdvance ?: UNAVAILABLE
    val name = if (group == "2G") "Channel $number" else "Cell $number"
    val key = if (group == "2G") name else "$hz $number"  // As the dongle does it
    val where = listOf(cell.cellIdentity.operatorAlphaLong, hz?.let(::megahertz)).filterNot { it.isNullOrEmpty() }.joinToString()
    devices.hear(group, Sighting(key, name, where, if (isOneTone) dbm + ALL_TONES else dbm, mapOf(
      "This phone" to if (cell.isRegistered) "Registered" else "Not registered",
      "Network" to network?.let { "$country-$it" },
      "Band" to hz?.let { bandAt(it, group) },
      "Location area" to "$area".takeIf { area != UNAVAILABLE },
      "Cell identity" to "$id".takeIf { id != UNAVAILABLE_LONG && id != UNAVAILABLE.toLong() },
      "Distance" to if (steps == UNAVAILABLE) null else "About ${steps * STEP_METRES + STEP_METRES / 2} m",
      "RSRP" to if (isOneTone) "$dbm dBm" else null)), "$group/$key")
  }
}

// From the number of a channel to its frequency, in the bands of Europe. 3GPP TS 38.104, 36.104, 25.104 and 45.005.
private fun hzOf5G(channel: Int) = when (channel) {
  in 0 until 600_000 -> channel * 5_000L
  in 600_000..2_016_666 -> 3_000_000_000 + (channel - 600_000) * 15_000L
  else -> null
}

private fun hzOf4G(channel: Int): Long? {
  val band = BANDS.find { channel in it.channels } ?: return null
  return band.from * 1_000_000L + (channel - band.channels.first) * 100_000L
}

private fun hzOf3G(channel: Int) = when (channel) {
  in 2_937..3_088 -> 340_000_000 + channel * 200_000L
  in 10_562..10_838 -> channel * 200_000L
  else -> null
}

private fun hzOf2G(channel: Int) = when (channel) {
  in 0..124 -> 935_000_000 + channel * 200_000L
  in 512..885 -> 1_805_200_000 + (channel - 512) * 200_000L
  in 955..1_023 -> 935_000_000 + (channel - 1_024) * 200_000L
  else -> null
}
