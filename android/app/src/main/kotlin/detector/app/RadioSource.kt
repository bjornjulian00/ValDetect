package detector.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import detector.Devices
import detector.Dongle
import detector.DongleLost
import detector.GROUPS
import detector.STOPS
import detector.SOUND_RATE
import detector.Scanner
import detector.Station
import detector.clock
import detector.megahertz
import kotlin.concurrent.thread

const val REALTEK = 0x0bda
const val RTL2832U = 0x2838
const val RETRY_MILLIS = 1000L
const val SPEAKER_BYTES = 48_000  // Half a second, so a late piece is not heard

private val ONE_AT_A_TIME = Any()  // Android can open a second screen while the first is still letting go of the dongle

class RadioSource(private val context: Context) : Source {
  override val name = "Radio"
  override val groups = GROUPS
  override val devices = Devices()
  @Volatile override var lockedTo = ""
  @Volatile override var playing: Station? = null
  override val status get() = scanner?.let { "Listening at " + megahertz(it.tunedTo) } ?: need

  private val usb = context.getSystemService(UsbManager::class.java)
  @Volatile private var need = ""
  @Volatile private var scanner: Scanner? = null
  @Volatile private var worker: Thread? = null
  @Volatile private var asked = false

  override fun start() {
    asked = false
    val previous = worker
    worker = thread {
      previous?.join()
      while (worker == Thread.currentThread()) {
        listen()
        Thread.sleep(RETRY_MILLIS)
      }
    }
  }

  override fun stop() {
    worker = null
  }

  private fun listen() {
    val device = usb.deviceList.values.find { it.vendorId == REALTEK && it.productId == RTL2832U }
    if (device == null) {
      asked = false
      need = "Plug in the RTL-SDR dongle"
      devices.forgetBefore(clock())
      return
    }
    if (!usb.hasPermission(device)) {
      need = "Allow the app to use the dongle, or plug it in again"
      askFor(device)
      return
    }
    try {
      synchronized(ONE_AT_A_TIME) { scan(device) }
    } catch (lost: DongleLost) {
      need = "Lost the dongle, trying again"
    }
    scanner = null
  }

  private fun askFor(device: UsbDevice) {
    if (asked) return
    asked = true
    val answer = Intent("detector.app.USB").setPackage(context.packageName)
    usb.requestPermission(device, PendingIntent.getBroadcast(context, 0, answer, PendingIntent.FLAG_MUTABLE))
  }

  private fun scan(device: UsbDevice) {
    val link = AndroidUsb(device, open(device))
    val speaker = speaker()
    try {
      val dongle = Dongle(link)
      if (!dongle.start()) {
        need = "This is not an RTL-SDR Blog V4"
        return
      }
      val scanning = Scanner(dongle, STOPS, devices) { speaker.write(it, 0, it.size) }
      scanner = scanning
      while (worker == Thread.currentThread()) {
        scanning.lockedTo = lockedTo
        scanning.station = playing
        scanning.step()
      }
      dongle.stop()
    } finally {
      link.close()
      speaker.release()
    }
  }

  private fun open(device: UsbDevice): UsbDeviceConnection {
    try {
      return usb.openDevice(device) ?: throw DongleLost()
    } catch (unplugged: IllegalArgumentException) {
      throw DongleLost()
    }
  }

  private fun speaker(): AudioTrack {
    val format = AudioFormat.Builder().setSampleRate(SOUND_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
    val use = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    return AudioTrack.Builder().setAudioFormat(format).setAudioAttributes(use).setBufferSizeInBytes(SPEAKER_BYTES).build().apply { play() }
  }
}
