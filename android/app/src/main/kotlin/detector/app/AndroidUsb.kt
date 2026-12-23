package detector.app

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbRequest
import detector.DongleLost
import detector.UsbLink
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

const val CONTROL_TIMEOUT = 300
const val STREAM_TIMEOUT = 1000L
const val BLOCKS = 16
const val BLOCK_BYTES = 64 * 1024

// Keeps several reads waiting at once, so the next is ready the moment one fills.
class AndroidUsb(device: UsbDevice, private val connection: UsbDeviceConnection) : UsbLink {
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

  override fun startStream() {
    for (request in requests) queue(request)
  }

  override fun readStream(bytes: Int): ByteArray {
    val data = ByteArray(bytes)
    var filled = 0
    while (filled < bytes) {
      val request = current ?: nextFilled()
      val buffer = request.clientData as ByteBuffer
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

  private fun queue(request: UsbRequest) {
    val buffer = request.clientData as ByteBuffer
    buffer.clear()
    if (!request.queue(buffer)) throw DongleLost()
    waiting = waiting + 1
  }

  private fun nextFilled(): UsbRequest {
    val request = finished()
    (request.clientData as ByteBuffer).flip()
    return request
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
