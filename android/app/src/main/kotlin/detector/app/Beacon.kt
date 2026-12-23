package detector.app

const val COUNTRY = 7
const val LOAD = 11
const val CISCO = 133
const val VENDOR = 221
const val WPS = 0x0050f204
const val WPS_MAKER = 0x1021
const val WPS_MODEL = 0x1023

// What an access point says about itself in one element of its beacon.
fun beaconFacts(id: Int, bytes: ByteArray): Map<String, String> {
  if (id == COUNTRY && bytes.size >= 2) return mapOf("Country" to text(bytes, 0, 2))
  if (id == LOAD && bytes.size >= 3) return mapOf(
    "Clients" to (byte(bytes, 0) + byte(bytes, 1) * 256).toString(),
    "Channel in use" to "${byte(bytes, 2) * 100 / 255}%")
  if (id == CISCO && bytes.size >= 26) return mapOf("AP name" to text(bytes, 10, 16))
  if (id == VENDOR && bytes.size >= 4 && pair(bytes, 0) * 65536 + pair(bytes, 2) == WPS) return wpsFacts(bytes)
  return emptyMap()
}

// WPS is a list of fields, each a two byte type, a two byte length and a value.
private fun wpsFacts(bytes: ByteArray): Map<String, String> {
  val facts = mutableMapOf("WPS" to "On")
  var at = 4
  while (at + 4 <= bytes.size) {
    val type = pair(bytes, at)
    val length = pair(bytes, at + 2)
    at += 4
    if (at + length > bytes.size) break
    if (type == WPS_MAKER) facts["Maker"] = text(bytes, at, length)
    if (type == WPS_MODEL) facts["Model"] = text(bytes, at, length)
    at += length
  }
  return facts.filterValues { it != "" }
}

private fun byte(bytes: ByteArray, at: Int): Int {
  return bytes[at].toInt() and 0xff
}

private fun pair(bytes: ByteArray, at: Int): Int {
  return byte(bytes, at) * 256 + byte(bytes, at + 1)
}

private fun text(bytes: ByteArray, at: Int, length: Int): String {
  return readable(bytes.copyOfRange(at, at + length))
}

fun readable(bytes: ByteArray): String {
  return String(bytes).filter { !it.isISOControl() }.trim()
}
