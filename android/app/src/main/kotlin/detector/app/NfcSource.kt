package detector.app

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.NfcAdapter.*
import android.nfc.Tag
import android.nfc.tech.*
import android.provider.Settings
import detector.*

const val BADGE_MILLIS = 10 * 60_000L
const val ANY_BADGE = FLAG_READER_NFC_A or FLAG_READER_NFC_B or FLAG_READER_NFC_F or FLAG_READER_NFC_V
const val QUIETLY = FLAG_READER_NO_PLATFORM_SOUNDS or FLAG_READER_SKIP_NDEF_CHECK

// Tells what kind of badge is held against the phone. This one can't just listen: a badge has no power until the phone gives it some,
// and no name until it is asked.
class NfcSource(context: Context) : Source(context, "NFC", R.drawable.contactless, "", emptyList()) {
  private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(context)
  private var reader: Activity? = null

  override fun switchPlace() = Settings.Panel.ACTION_NFC

  override fun order(found: Set<String>) = found.reversed()  // The newest on top

  override fun listen() {
    devices.forgetBefore(clock() - BADGE_MILLIS)
    if (!isReady(adapter?.isEnabled == true)) {
      reader = null
      return
    }
    if (devices.all().isEmpty()) problem = Problem("Hold a badge against the phone")
    if (reader == activity) return
    reader = activity
    activity?.let { adapter?.enableReaderMode(it, ::read, ANY_BADGE or QUIETLY, null) }
  }

  override fun rest() {
    reader?.takeIf { !it.isDestroyed }?.let { adapter?.disableReaderMode(it) }
    reader = null
  }

  private fun read(tag: Tag) {
    val smart = IsoDep.get(tag)
    val plain = NfcA.get(tag)
    val (standard, number) = when {
      plain != null -> TYPE_A to tag.id
      NfcV.get(tag) != null -> VICINITY to tag.id.reversedArray()
      NfcF.get(tag) != null -> FELICA to tag.id
      else -> TYPE_B to tag.id
    }
    val kind = plain?.sak?.toInt() ?: SMART
    val found = (smart ?: plain).use { link ->
      badgeFrom(standard, hex(number), kind, hex(smart?.historicalBytes)) { if (link == null) "" else ask(link, it) }
    }
    devices.hear(found.name, found)
    unfolded = setOf(found.name)
    opened = found.key
  }

  // A badge that is asked something it does not know falls silent, until it is greeted again.
  private fun ask(link: TagTechnology, question: String) = runCatching {
    if (!link.isConnected) link.connect()
    val bytes = question.hexToByteArray()
    hex(if (link is IsoDep) link.transceive(bytes) else (link as NfcA).transceive(bytes))
  }.getOrElse {
    runCatching { link.close() }
    ""
  }

  private fun hex(bytes: ByteArray?) = bytes?.toHexString(HexFormat.UpperCase).orEmpty()
}
