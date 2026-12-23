package detector.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import detector.Devices
import detector.Dongle
import detector.DongleLost
import detector.GROUPS
import detector.STOPS
import detector.Scanner
import detector.megahertz
import kotlin.concurrent.thread

const val REALTEK = 0x0bda
const val RTL2832U = 0x2838
const val RETRY_MILLIS = 1000L

class RadioSource(private val context: Context) : Source {
  override val name = "Radio"
  override val groups = GROUPS
  override val devices = Devices()
  override var lockedTo = ""
  override val status get() = scanner?.let { "Listening at " + megahertz(it.tunedTo) } ?: need

  private val usb = context.getSystemService(UsbManager::class.java)
  @Volatile private var need = ""
  @Volatile private var scanner: Scanner? = null
  @Volatile private var worker: Thread? = null
  private var asked = false

  override fun start() {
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
      return
    }
    if (!usb.hasPermission(device)) {
      need = "Allow the app to use the dongle"
      askFor(device)
      return
    }
    try {
      scan(device)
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
    val link = AndroidUsb(device, usb.openDevice(device) ?: throw DongleLost())
    try {
      val dongle = Dongle(link)
      if (!dongle.start()) {
        need = "This is not an RTL-SDR Blog V4"
        return
      }
      val scanning = Scanner(dongle, STOPS, devices)
      scanner = scanning
      while (worker == Thread.currentThread()) {
        scanning.lockedTo = lockedTo
        scanning.step()
      }
      dongle.stop()
    } finally {
      link.close()
    }
  }
}
