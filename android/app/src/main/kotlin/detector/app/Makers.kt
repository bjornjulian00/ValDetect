package detector.app

import android.content.Context

// Who made the hardware behind an address. The list is Wireshark's, by the first 6, 7 or 9 digits.
class Makers(context: Context) {
  private val names = context.assets.open("makers.txt").bufferedReader().useLines { lines ->
    lines.associate { it.substringBefore(' ') to it.substringAfter(' ') }
  }

  fun of(address: String): String {
    val digits = address.replace(":", "").lowercase()
    if (digits[1] in "2367abef") return "(private address)"  // Made up by the device, so it names nobody
    return names[digits.take(9)] ?: names[digits.take(7)] ?: names[digits.take(6)] ?: "(unknown maker)"
  }
}
