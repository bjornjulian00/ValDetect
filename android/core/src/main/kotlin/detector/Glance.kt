package detector

// What of a device goes on its card, so that a long list can be read at a glance. The colour says how safe it is.

enum class Tone { PLAIN, SAFE, COMPANY, WEAK, ALERT }  // From quiet to loud

data class Mark(val text: String, val tone: Tone = Tone.PLAIN)

private val SECURITY = mapOf("Open" to Tone.ALERT, "WEP" to Tone.ALERT, "WPA" to Tone.ALERT, "WPA2" to Tone.WEAK, "WPA2/3" to Tone.WEAK,
  "OWE" to Tone.WEAK, "WPA3" to Tone.SAFE, "WPA2-E" to Tone.COMPANY, "WPA3-E" to Tone.COMPANY)
private val PLAIN = listOf("Standard", "Type", "Altitude", "Speed", "Activity", "Button", "Command", "State", "Window", "Spreading factor",
  "Programme", "Protocol")

fun channelOf(device: Device) = device.facts["Channel"] ?: device.name.substringAfter("Channel ", "").substringBefore(' ')

// What a folded group holds, in a few words.
fun summaryOf(devices: List<Device>): String {
  val channels = devices.mapNotNull { it.facts["Channel"] }.distinct()
  if (channels.isNotEmpty()) return "Ch " + channels.joinToString()
  return devices.filter { it.name != it.group }.map { it.name }.distinct().joinToString()
}

fun marksOf(device: Device) = device.facts.mapNotNull { (label, value) -> markOf(label, value) }.sortedByDescending { it.tone }

// The rest of the facts wait in the details.
private fun markOf(label: String, value: String): Mark? = when (label) {
  "Security" -> Mark(value, SECURITY[value] ?: Tone.PLAIN)
  "WPS" -> Mark("WPS", Tone.WEAK)
  "Clients" -> Mark(if (value == "1") "1 client" else "$value clients")
  "Encryption" -> encryptionMark(value)
  "Code" -> if (value.startsWith("Fixed")) Mark("Fixed code", Tone.ALERT) else Mark("Rolling code", Tone.SAFE)
  "Can be copied" -> if (value == "Yes") Mark("Easy to copy", Tone.ALERT) else if (value == WITH_KEYS) Mark("Hard to copy", Tone.SAFE)
    else Mark("Copy may work", Tone.WEAK)
  "Owner" -> if (value == "Away") Mark("Owner away", Tone.ALERT) else Mark("Owner near", Tone.SAFE)
  "WhisperPair" -> Mark("WhisperPair", Tone.ALERT)
  "Watch out", "Blocks" -> Mark(value, Tone.ALERT)
  "Pairing mode" -> if (value == "On") Mark("Pairing", Tone.WEAK) else null
  "Nearby sharing" -> if (value == "Everyone") Mark("Shares with everyone", Tone.WEAK) else null
  "Case" -> if (value == "Open") Mark("Case open", Tone.WEAK) else null
  "Battery" -> if (value == "Low" || value == "Critical") Mark("Battery low") else null
  in PLAIN -> Mark(value.substringBefore(" ("))
  else -> null
}

private fun encryptionMark(value: String) = when {
  value == "None" -> Mark("Not encrypted", Tone.ALERT)
  value.startsWith("None") -> Mark("Signed", Tone.SAFE)  // Anyone can read it, but nobody can make one up
  "broken" in value -> Mark("Broken encryption", Tone.ALERT)
  value == "S0" || value == "3DES" -> Mark("Old encryption", Tone.WEAK)
  else -> Mark("Encrypted", Tone.SAFE)
}
