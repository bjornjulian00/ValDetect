package nl.valdetect

import android.Manifest.permission.*
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.provider.Settings
import android.telephony.CellInfo
import android.telephony.CellInfo.UNAVAILABLE
import android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID
import android.telephony.TelephonyManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.*
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SourceTest {
  private val app = RuntimeEnvironment.getApplication() as App
  private val phone = shadowOf(app)
  private val location = shadowOf(app.getSystemService(LocationManager::class.java))
  private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

  // The radios work on their own thread, so give them a moment.
  private fun <T> expect(wanted: T, find: () -> T) {
    for (n in 0 until 100) if (find() != wanted) Thread.sleep(100)
    assertEquals(wanted, find())
  }

  private fun fix(source: Source, problem: String): String? {
    expect(problem) { source.problem?.text }
    source.problem?.solve()
    return phone.nextStartedActivity?.action
  }

  private fun flip(source: Source, isOn: Boolean): String? {
    expect(isOn) { source.isOn }
    source.flip()
    return phone.nextStartedActivity.action
  }

  @Test
  fun asksForNoMoreThanItNeeds() {
    val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
    val needed = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_WIFI_STATE, CHANGE_WIFI_STATE, BLUETOOTH_SCAN, BLUETOOTH_CONNECT, NFC)
    assertEquals(needed, asked.filter { it.startsWith("android.") })
  }

  @Test
  fun sendsYouToWhatIsOff() {
    val wifi = app.sources[2]
    val radio = shadowOf(app.getSystemService(WifiManager::class.java))
    location.setLocationEnabled(false)
    wifi.start(activity)
    assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, fix(wifi, "Wi-Fi needs your permission"))
    assertNull(wifi.isOn)
    radio.setWifiState(WifiManager.WIFI_STATE_DISABLED)
    phone.grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
    assertEquals(Settings.Panel.ACTION_WIFI, flip(wifi, isOn = false))
    radio.setWifiState(WifiManager.WIFI_STATE_ENABLED)
    assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, fix(wifi, "Android needs location on for this"))
    location.setLocationEnabled(true)
    expect(null) { wifi.problem }
    assertEquals(Settings.Panel.ACTION_WIFI, flip(wifi, isOn = true))
    wifi.stop()
  }

  @Test
  fun keepsBluetoothSilentUntilToldOtherwise() {
    val bluetooth = app.sources[3]
    val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    val scanner = shadowOf(adapter.bluetoothLeScanner)
    fun scans() = scanner.activeScans.map { it.scanSettings()?.scanType }
    phone.grantPermissions(BLUETOOTH_SCAN, BLUETOOTH_CONNECT, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
    location.setLocationEnabled(true)
    shadowOf(adapter).setEnabled(false)
    bluetooth.start(activity)
    assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, flip(bluetooth, isOn = false))
    shadowOf(adapter).setEnabled(true)
    expect(listOf(ScanSettings.SCAN_TYPE_PASSIVE)) { scans() }
    assertEquals(TURN_OFF, flip(bluetooth, isOn = true))
    bluetooth.toggleActive()
    expect(listOf(ScanSettings.SCAN_TYPE_ACTIVE)) { scans() }
    bluetooth.stop()
    expect(emptyList()) { scans() }
  }

  @Test
  fun takesTurnsWithTheDongle() {
    val (radio, cellular) = app.sources
    radio.start(activity)
    expect("No RTL-SDR dongle connected") { radio.problem?.text }
    cellular.start(activity)
    Thread.sleep(2 * SECOND)
    assertNull(cellular.problem)
    radio.stop()
    expect("Connect the dongle for other networks") { cellular.problem?.text }
    cellular.stop()
  }

  private fun cell(number: Int, channel: Int, isOurs: Boolean = false): CellInfo {
    val identity = CellIdentityLteBuilder.newBuilder().setPci(number).setEarfcn(channel).setLongOperatorName("")
    if (isOurs) identity.setLongOperatorName("KPN").setMcc("204").setMnc("08").setTac(5).setCi(31604492)
    val strength = CellSignalStrengthLteBuilder.newBuilder().setRsrp(-95).setTimingAdvance(if (isOurs) 7 else UNAVAILABLE)
    return CellInfoLteBuilder.newBuilder().setRegistered(isOurs).setCellIdentity(identity.build()).setCellSignalStrength(strength.build()).build()
  }

  @Test
  fun asksTheModemForMasts() {
    shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS, true)
    phone.grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
    location.setLocationEnabled(true)
    val manager = app.getSystemService(TelephonyManager::class.java)
    val modem = shadowOf(manager)
    modem.setTelephonyManagerForSubscriptionId(INVALID_SUBSCRIPTION_ID, manager)
    val new = CellInfoNrBuilder.newBuilder().setCellIdentity(CellIdentityNrBuilder.newBuilder().setPci(512).setNrarfcn(636_000).build())
      .setCellSignalStrength(CellSignalStrengthNrBuilder.newBuilder().setSsRsrp(-104).build()).build()
    modem.setCallbackCellInfos(listOf(cell(88, 6300, isOurs = true), cell(12, 1300), new))
    val cellular = app.sources[1]
    fun found() = cellular.heard().map { "${it.group} ${it.name}, ${it.where}, ${it.facts["Band"]}" }.sorted()
    val wanted = listOf("4G Cell 12, 1815 MHz, B3 (1800 MHz)", "4G Cell 88, KPN, 806 MHz, B20 (800 MHz)", "5G Cell 512, 3540 MHz, n78 (3500 MHz)")
    cellular.start(activity)
    expect(wanted) { found() }
    val facts = cellular.heard().single { it.name == "Cell 88" }.facts
    assertEquals("Registered, 204-08, About 585 m, -95 dBm", listOf("This phone", "Network", "Distance", "RSRP").joinToString { facts[it]!! })
    assertEquals(listOf("4G", "5G"), cellular.order(setOf("4G", "5G")).sorted())
    Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
    expect(listOf("Cellular is off", "Connect the dongle for other networks")) { cellular.problems.map { it.text } }
    cellular.stop()
    Thread.sleep(2 * SECOND)
    cellular.devices.hear("4G", Sighting("806000000 88", "Cell 88", "806 MHz", -60), "4G/806000000 88")  // As the dongle does
    assertEquals(wanted, found())
  }

  // Android has no public way to make a badge up.
  private fun classic(): Tag {
    val make = Tag::class.java.getDeclaredMethod(
      "createMockTag", ByteArray::class.java, IntArray::class.java, Array<Bundle>::class.java, Long::class.java)
    val answer = Bundle().apply { putShort("sak", 8) }
    return make.invoke(null, "1234ABCD".hexToByteArray(), intArrayOf(1), arrayOf(answer), 0L) as Tag
  }

  @Test
  fun readsBadgesOnlyWhileOpen() {
    shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
    val nfc = app.sources[4]
    val reader = shadowOf(NfcAdapter.getDefaultAdapter(app))
    reader.setEnabled(false)
    nfc.start(activity)
    assertEquals(Settings.Panel.ACTION_NFC, flip(nfc, isOn = false))
    assertFalse(reader.isInReaderMode)
    reader.setEnabled(true)
    expect(true) { reader.isInReaderMode }
    assertEquals("Hold a badge against the phone", nfc.problem?.text)
    reader.dispatchTagDiscovered(classic())
    assertEquals(listOf("MIFARE Classic 1K, Number 1234ABCD"), nfc.devices.all().map { "${it.name}, ${it.where}" })
    assertEquals("1234ABCD", nfc.opened)
    nfc.stop()
    expect(false) { reader.isInReaderMode }
  }

  private fun field(type: Int, value: String) = byteArrayOf(0x10, type.toByte(), 0, value.length.toByte()) + value.toByteArray()

  @Test
  fun readsWifiBeacons() {
    val wps = "0050f204".hexToByteArray()
    assertEquals(mapOf("Clients" to "300", "Channel load" to "50%"), beaconFacts(LOAD, "2c01800000".hexToByteArray()))
    assertEquals(mapOf("Country" to "NL"), beaconFacts(COUNTRY, "NL ".toByteArray()))
    assertEquals("lobby-ap", readable(beaconFacts(CISCO, ByteArray(10) + "lobby-ap".toByteArray() + ByteArray(12))["AP name"]))
    val both = wps + field(0x44, "\u0002") + field(0x21, "AVM") + field(0x23, "FRITZ!Box")
    assertEquals(mapOf("WPS" to "On", "Maker" to "AVM", "Model" to "FRITZ!Box"), beaconFacts(VENDOR, both))
    assertEquals(mapOf("WPS" to "On"), beaconFacts(VENDOR, wps + field(0x21, "AVM").dropLast(1)))
    assertEquals(emptyMap(), beaconFacts(VENDOR, "0050f20201".hexToByteArray()))
    val random = Random(1)
    val starts = listOf(ByteArray(0), wps, wps + byteArrayOf(0x10, 0x21))
    repeat(200_000) { beaconFacts(listOf(COUNTRY, LOAD, CISCO, VENDOR)[it % 4], starts.random(random) + random.nextBytes(random.nextInt(40))) }
  }
}
