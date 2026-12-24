package nl.valdetect

import android.content.Context
import android.net.wifi.*
import android.net.wifi.WifiInfo.*
import android.os.SystemClock
import android.provider.Settings

const val PAUSE_MILLIS = 5_000L
const val THROTTLED_MILLIS = 31_000L  // Android allows four scans in two minutes
const val FORGET_SCANS = 3
const val FRESH_MICROS = 30_000_000L  // What the phone itself saw this lately is worth showing right away
val WIDTHS = listOf("20 MHz", "40 MHz", "80 MHz", "160 MHz", "80 + 80 MHz", "320 MHz")
val STANDARDS = mapOf(
  ScanResult.WIFI_STANDARD_LEGACY to "802.11a/b/g",
  ScanResult.WIFI_STANDARD_11N to "Wi-Fi 4",
  ScanResult.WIFI_STANDARD_11AC to "Wi-Fi 5",
  ScanResult.WIFI_STANDARD_11AX to "Wi-Fi 6",
  ScanResult.WIFI_STANDARD_11AD to "WiGig",
  ScanResult.WIFI_STANDARD_11BE to "Wi-Fi 7")

const val COUNTRY = 7
const val LOAD = 11
const val CISCO = 133
const val VENDOR = 221
const val WPS = 0x0050f204
val WPS_FIELDS = mapOf(0x1021 to "Maker", 0x1023 to "Model")

// Access points, grouped by network.
class WifiSource(context: Context, private val makers: Makers) : Source(context, "Wi-Fi", R.drawable.wifi, "dBm", LOCATION) {
  private val wifi = context.getSystemService(WifiManager::class.java)
  private var scannedAt = -THROTTLED_MILLIS
  private var heardUpTo = 0L

  @Suppress("DEPRECATION")  // Asking for a scan is, but nothing took its place
  override fun listen() {
    val pause = if (wifi.isScanThrottleEnabled) THROTTLED_MILLIS else PAUSE_MILLIS
    devices.forgetBefore(clock() - pause * FORGET_SCANS - PAUSE_MILLIS)
    if (!isReady(wifi.isWifiEnabled)) return
    if (clock() - scannedAt >= pause && wifi.startScan()) scannedAt = clock()
    heardUpTo = maxOf(heardUpTo, SystemClock.elapsedRealtimeNanos() / 1000 - FRESH_MICROS)
    val fresh = wifi.scanResults.filter { it.timestamp > heardUpTo }
    for (result in fresh) hear(result)
    heardUpTo = fresh.maxOfOrNull { it.timestamp } ?: heardUpTo
  }

  override fun switchPlace() = Settings.Panel.ACTION_WIFI

  // There are so many of these that they stay calm: a network only has the picture, and each access point below it only its band.
  override fun cardOf(group: String, devices: List<Device>): Card {
    return Card(group, super.cardOf(group, devices).marks + Mark("${devices.size} APs"), tone = Tone.PLAIN)
  }

  override fun cardOf(device: Device, isAlone: Boolean): Card {
    if (isAlone) return Card(device.group, marksOf(device.facts - "Standard"), device.where, tone = Tone.PLAIN)
    val card = super.cardOf(device, false)
    return Card(card.title, card.marks, number = card.note.substringBefore(' '), note = "GHz", tone = Tone.PLAIN)
  }

  private fun hear(result: ScanResult) {
    val beacon = result.informationElements.map { element ->
      beaconFacts(element.id, ByteArray(element.bytes.remaining()).also { element.bytes.get(it) })
    }.fold(emptyMap<String, String?>()) { all, facts -> all + facts }
    val network = readable(result.wifiSsid?.bytes?.decodeToString()).ifEmpty { "Hidden network" }
    val maker = readable(beacon["Maker"]).ifEmpty { makers.of(result.BSSID) }
    val name = readable(beacon["AP name"]).ifEmpty { network }
    devices.hear(network, Sighting(result.BSSID, name, maker.orEmpty(), result.level, mapOf(
      "BSSID" to result.BSSID,
      "Maker" to maker,
      "Security" to securityOf(result),
      "Channel" to "${ScanResult.convertFrequencyMhzToChannelIfSupported(result.frequency)}",
      "Band" to bandOf(result.frequency)) + (beacon - "Maker") + mapOf(
      "Standard" to STANDARDS[result.wifiStandard],
      "Channel width" to WIDTHS.getOrNull(result.channelWidth))))
  }

  private fun bandOf(megahertz: Int) = when {
    megahertz < 3000 -> "2.4 GHz"
    megahertz < 5925 -> "5 GHz"
    megahertz < 8000 -> "6 GHz"
    else -> "60 GHz"
  }

  // The weakest way in comes first, except that WPA2/3 says it takes either.
  private fun securityOf(result: ScanResult): String {
    val types = result.securityTypes
    return when {
      SECURITY_TYPE_OPEN in types -> "Open"
      SECURITY_TYPE_WEP in types -> "WEP"
      SECURITY_TYPE_PSK in types && SECURITY_TYPE_SAE in types -> "WPA2/3"
      SECURITY_TYPE_PSK in types -> if ("RSN" in result.capabilities) "WPA2" else "WPA"
      SECURITY_TYPE_SAE in types -> "WPA3"
      SECURITY_TYPE_EAP in types -> "WPA2-E"
      SECURITY_TYPE_EAP_WPA3_ENTERPRISE in types || SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT in types -> "WPA3-E"
      SECURITY_TYPE_OWE in types -> "OWE"
      else -> "Unknown security"
    }
  }
}

// What an access point says about itself in one element of its beacon.
fun beaconFacts(id: Int, bytes: ByteArray): Map<String, String?> {
  fun number(start: Int, count: Int) = (start until start + count).fold(0) { sum, n -> (sum shl 8) + (bytes[n].toInt() and 0xff) }
  if (id == COUNTRY && bytes.size >= 2) return mapOf("Country" to String(bytes, 0, 2))
  if (id == LOAD && bytes.size >= 3) return mapOf(
    "Clients" to (number(0, 1) + 256 * number(1, 1)).toString(), "Channel load" to "${number(2, 1) * 100 / 255}%")
  if (id == CISCO && bytes.size >= 26) return mapOf("AP name" to String(bytes, 10, 16))
  if (id != VENDOR || bytes.size < 4 || number(0, 4) != WPS) return emptyMap()

  // WPS is a list of fields, each a two byte type, a two byte length and a value
  val facts = mutableMapOf<String, String?>("WPS" to "On")
  var start = 4
  while (start + 4 <= bytes.size) {
    val label = WPS_FIELDS[number(start, 2)]
    val length = number(start + 2, 2)
    start = start + 4
    if (start + length > bytes.size) break
    if (label != null) facts[label] = String(bytes, start, length)
    start = start + length
  }
  return facts
}
