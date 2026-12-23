package detector.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import detector.Devices
import detector.Sighting
import detector.clock
import kotlin.concurrent.thread

const val POLL_MILLIS = 1000L
const val PAUSE_MILLIS = 5_000L
const val THROTTLED_MILLIS = 31_000L  // Android allows four scans in two minutes
const val FORGET_SCANS = 3
val WIDTHS = listOf("20 MHz", "40 MHz", "80 MHz", "160 MHz", "80 + 80 MHz", "320 MHz")
val STANDARDS = mapOf(
  ScanResult.WIFI_STANDARD_LEGACY to "Before Wi-Fi 4",
  ScanResult.WIFI_STANDARD_11N to "Wi-Fi 4",
  ScanResult.WIFI_STANDARD_11AC to "Wi-Fi 5",
  ScanResult.WIFI_STANDARD_11AX to "Wi-Fi 6",
  ScanResult.WIFI_STANDARD_11AD to "WiGig",
  ScanResult.WIFI_STANDARD_11BE to "Wi-Fi 7")

// Access points, grouped by network. A locked network is the only one shown.
class WifiSource(private val context: Context) : Source {
  override val name = "Wi-Fi"
  override val permissions = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
  override val devices = Devices()
  override val groups get() =
    if (lockedTo != "") listOf(lockedTo)
    else devices.all().sortedByDescending { it.best }.map { it.group }.distinct()
  @Volatile override var lockedTo = ""
  @Volatile override var status = ""

  private val wifi = context.getSystemService(WifiManager::class.java)
  private val location = context.getSystemService(LocationManager::class.java)
  private val makers by lazy { Makers(context) }
  @Volatile private var worker: Thread? = null
  private var scannedAt = 0L
  private var heardUpTo = 0L

  override fun start() {
    val previous = worker
    worker = thread {
      previous?.join()
      scannedAt = 0
      heardUpTo = SystemClock.elapsedRealtimeNanos() / 1000
      while (worker == Thread.currentThread()) {
        listen()
        Thread.sleep(POLL_MILLIS)
      }
    }
  }

  override fun stop() {
    worker = null
  }

  private fun listen() {
    status = need()
    if (status != "") return
    val pause = if (wifi.isScanThrottleEnabled) THROTTLED_MILLIS else PAUSE_MILLIS
    status = "Scanning every ${pause / 1000} seconds"
    if (clock() - scannedAt >= pause && wifi.startScan()) scannedAt = clock()
    val fresh = wifi.scanResults.filter { it.timestamp > heardUpTo }
    for (result in fresh) hear(result)
    heardUpTo = fresh.maxOfOrNull { it.timestamp } ?: heardUpTo
    devices.forgetBefore(clock() - pause * FORGET_SCANS - PAUSE_MILLIS)
  }

  private fun need(): String {
    if (context.checkSelfPermission(ACCESS_FINE_LOCATION) != PERMISSION_GRANTED) return "Allow precise location to see Wi-Fi"
    if (!wifi.isWifiEnabled) return "Turn on Wi-Fi"
    if (!location.isLocationEnabled) return "Turn on location, Android hides Wi-Fi without it"
    return ""
  }

  private fun hear(result: ScanResult) {
    val facts = LinkedHashMap<String, String>()
    for (element in result.informationElements) {
      val bytes = ByteArray(element.bytes.remaining())
      element.bytes.get(bytes)
      facts += beaconFacts(element.id, bytes)
    }
    val network = readable(result.wifiSsid?.bytes ?: ByteArray(0)).ifEmpty { "(hidden)" }
    val channel = ScanResult.convertFrequencyMhzToChannelIfSupported(result.frequency)
    val where = "Channel $channel, ${band(result.frequency)}, ${security(result)}"
    val sighting = Sighting(result.BSSID, facts.remove("Maker") ?: makers.of(result.BSSID), where, result.level)
    sighting.facts["Address"] = result.BSSID
    STANDARDS[result.wifiStandard]?.let { sighting.facts["Standard"] = it }
    WIDTHS.getOrNull(result.channelWidth)?.let { sighting.facts["Width"] = it }
    sighting.facts += facts
    devices.hear(network, sighting)
  }

  private fun band(megahertz: Int): String {
    if (megahertz < 3000) return "2.4 GHz"
    if (megahertz < 5925) return "5 GHz"
    if (megahertz < 8000) return "6 GHz"
    return "60 GHz"
  }

  // The weakest way in comes first, except that WPA2/3 says it takes either.
  private fun security(result: ScanResult): String {
    val types = result.securityTypes
    if (WifiInfo.SECURITY_TYPE_OPEN in types) return "OPEN"
    if (WifiInfo.SECURITY_TYPE_WEP in types) return "WEP"
    if (WifiInfo.SECURITY_TYPE_PSK in types && WifiInfo.SECURITY_TYPE_SAE in types) return "WPA2/3"
    if (WifiInfo.SECURITY_TYPE_PSK in types && "RSN" !in result.capabilities) return "WPA"
    if (WifiInfo.SECURITY_TYPE_PSK in types) return "WPA2"
    if (WifiInfo.SECURITY_TYPE_SAE in types) return "WPA3"
    if (WifiInfo.SECURITY_TYPE_EAP in types) return "WPA2-E"
    if (WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE in types) return "WPA3-E"
    if (WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT in types) return "WPA3-E"
    if (WifiInfo.SECURITY_TYPE_OWE in types) return "OWE"
    return "other security"
  }
}
