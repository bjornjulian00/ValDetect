package detector.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import detector.*
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

const val REALTEK = 0x0bda
const val RTL2832U = 0x2838
const val SPEAKER_BYTES = 48_000  // Half a second, so a late piece is not heard
const val CONTROL_TIMEOUT = 300
const val STREAM_TIMEOUT = 1000L
const val BLOCKS = 16
const val BLOCK_BYTES = 64 * 1024

// Everything the dongle can hear. It goes round all groups, or stays with the one that is folded out, or the device that is opened.
class RadioSource(context: Context) : Source(context, "Radio", R.drawable.radio, "dB", emptyList()) {
  private val usb = context.getSystemService(UsbManager::class.java)
  @Volatile private var playing: Station? = null

  override fun order(found: Set<String>) = GROUPS.sortedBy { it !in found }

  override fun toggle(group: String) {
    unfolded = if (group in unfolded) emptySet() else setOf(group)
  }

  override fun play(station: Station) {
    playing = station
    action = Action("Stop") {
      playing = null
      action = null
    }
  }

  override fun listen() {
    playing = null
    action = null
    val device = usb.deviceList.values.find { it.vendorId == REALTEK && it.productId == RTL2832U }
    if (device == null) {
      status = "No RTL-SDR dongle connected"
      devices.forgetBefore(clock())
      return
    }
    if (!usb.hasPermission(device)) {
      status = "The dongle needs your permission"
      val intent = Intent("detector.app.USB").setPackage(context.packageName)
      val answer = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
      action = Action("Allow") { usb.requestPermission(device, answer) }
      return
    }
    try {
      scan(device)
    } catch (lost: DongleLost) {
      status = "Dongle lost, retrying"
    }
  }

  private fun scan(device: UsbDevice) {
    val link = AndroidUsb(device, usb)
    val speaker = speaker()
    try {
      val dongle = Dongle(link)
      if (!dongle.start()) {
        status = "Not an RTL-SDR Blog V4"
        return
      }
      val scanner = Scanner(dongle, STOPS, devices, ::showFrequency) { speaker.write(it, 0, it.size) }
      while (isOnScreen) {
        scanner.lockedTo = unfolded.singleOrNull() ?: ""
        scanner.following = opened
        scanner.station = playing
        scanner.step()
      }
      scanner.finish()
      dongle.stop()
    } finally {
      link.close()
      speaker.release()
    }
  }

  private fun showFrequency(hz: Int) {
    val what = if (playing != null) "Playing" else if (unfolded.isEmpty()) "Listening at" else "Staying on ${unfolded.first()},"
    status = "$what ${megahertz(hz)}"
  }

  private fun speaker(): AudioTrack {
    val format = AudioFormat.Builder().setSampleRate(SOUND_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
    val use = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    return AudioTrack.Builder().setAudioFormat(format).setAudioAttributes(use).setBufferSizeInBytes(SPEAKER_BYTES).build().apply { play() }
  }
}

// Keeps several reads waiting at once, so the next is ready the moment one fills.
class AndroidUsb(device: UsbDevice, usb: UsbManager) : UsbLink {
  private val connection = runCatching { usb.openDevice(device) }.getOrNull() ?: throw DongleLost()  // It throws when just unplugged
  private val samples = device.getInterface(0)
  private val requests = List(BLOCKS) { UsbRequest() }
  private var waiting = 0
  private var current: UsbRequest? = null

  init {
    if (!connection.claimInterface(samples, true)) {
      connection.close()
      throw DongleLost()
    }
    for (request in requests) {
      request.initialize(connection, samples.getEndpoint(0))
      request.clientData = ByteBuffer.allocateDirect(BLOCK_BYTES)
    }
  }

  override fun send(value: Int, index: Int, data: ByteArray) {
    if (connection.controlTransfer(0x40, 0, value, index, data, data.size, CONTROL_TIMEOUT) < 0) throw DongleLost()
  }

  override fun ask(value: Int, index: Int, count: Int): ByteArray {
    val data = ByteArray(count)
    if (connection.controlTransfer(0xc0, 0, value, index, data, count, CONTROL_TIMEOUT) < 0) throw DongleLost()
    return data
  }

  override fun startStream() = requests.forEach { queue(it) }

  override fun readStream(bytes: Int): ByteArray {
    val data = ByteArray(bytes)
    var filled = 0
    while (filled < bytes) {
      val request = current ?: finished().also { bufferOf(it).flip() }
      val buffer = bufferOf(request)
      val count = minOf(buffer.remaining(), bytes - filled)
      buffer.get(data, filled, count)
      filled = filled + count
      current = request
      if (buffer.hasRemaining()) continue
      current = null
      queue(request)
    }
    return data
  }

  override fun stopStream() {
    current = null
    for (request in requests) request.cancel()
    while (waiting > 0) finished()
  }

  fun close() {
    for (request in requests) request.close()
    connection.releaseInterface(samples)
    connection.close()
  }

  private fun bufferOf(request: UsbRequest) = request.clientData as ByteBuffer

  private fun queue(request: UsbRequest) {
    bufferOf(request).clear()
    if (!request.queue(bufferOf(request))) throw DongleLost()
    waiting = waiting + 1
  }

  private fun finished(): UsbRequest {
    try {
      val request = connection.requestWait(STREAM_TIMEOUT) ?: throw DongleLost()
      waiting = waiting - 1
      return request
    } catch (late: TimeoutException) {
      throw DongleLost()
    }
  }
}
