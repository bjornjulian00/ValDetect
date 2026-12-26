package nl.valdetect

// What goes in a row of the list, so that a long one can be read at a glance: a name, a line about it, and a few labels that are always
// the same ones. Everything else waits on the page of the device. The colour of a label says how safe that is.

enum class Tone { PLAIN, SAFE, WEAK, ALERT }  // From quiet to loud

data class Mark(val text: String, val tone: Tone = Tone.PLAIN)

private val PLAIN = listOf("Activity", "Altitude", "Command", "Height", "Humidity", "Pressure", "Programme", "Speed", "State",
  "Temperature", "Window")

// What it is, who made it, and how it sends.
fun lineOf(device: Device): String {
  val facts = device.facts
  val parts = listOf(device.group, facts["Recognized as"] ?: facts["Maker"], facts["Network"], facts["Frequency"], facts["Type"])
  return (parts.filterNotNull() - device.name).distinct().joinToString(" · ")
}

// The loudest first.
fun marksOf(facts: Map<String, String>) = facts.mapNotNull { (label, value) -> markOf(label, value) }.sortedByDescending { it.tone }

private fun markOf(label: String, value: String): Mark? = when (label) {
  "Encryption" -> encryptionMark(value)
  "Code" -> if (value.startsWith("Fixed")) Mark("Fixed code", Tone.ALERT) else Mark("Rolling code", Tone.SAFE)
  "Owner" -> if (value == "Away") Mark("Owner away", Tone.ALERT) else Mark("Owner near", Tone.SAFE)
  "WhisperPair" -> Mark("WhisperPair", Tone.ALERT)
  "Watch out", "Blocks" -> Mark(value, Tone.ALERT)
  "Pairing mode" -> if (value == "On") Mark("Pairing", Tone.WEAK) else null
  "Nearby sharing" -> if (value == "Everyone") Mark("Shares with everyone", Tone.WEAK) else null
  "Case" -> if (value == "Open") Mark("Case open", Tone.WEAK) else null
  "Button" -> Mark("Button $value")
  in PLAIN -> Mark(value.substringBefore(" (").substringBefore(","))
  else -> null
}

private fun encryptionMark(value: String) = when (value) {
  "None" -> Mark("Not encrypted", Tone.ALERT)
  "None, but signed" -> Mark("Signed", Tone.SAFE)  // Anyone can read it, but nobody can make one up
  "S0" -> Mark("Old encryption", Tone.WEAK)
  else -> Mark("Encrypted", Tone.SAFE)
}
