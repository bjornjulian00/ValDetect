package detector

// The RTL2832U chip that digitises what the tuner hears and sends it over USB. The register values come from
// the maker's own driver, https://github.com/rtlsdrblog/rtl-sdr-blog

const val SETTLE_SECONDS = 0.01
const val USB_BLOCK = 1
const val SYSTEM_BLOCK = 2
const val BUS_BLOCK = 6

val SHAPING_FILTER = intArrayOf(  // The chip's own low pass filter, already packed the way it wants it
  0xca, 0xdc, 0xd7, 0xd8, 0xe0, 0xf2, 0x0e, 0x35, 0x06, 0x50, 0x9c, 0x0d, 0x71, 0x11, 0x14, 0x71, 0x74, 0x19, 0x41, 0xa5)

interface UsbLink {
  fun send(value: Int, index: Int, data: ByteArray)
  fun ask(value: Int, index: Int, count: Int): ByteArray
  fun startStream()
  fun readStream(bytes: Int): ByteArray  // Without gaps since the start
  fun stopStream()
}

class DongleLost : Exception("The dongle stopped answering")

class Demodulator(private val usb: UsbLink) {
  private fun bytesOf(value: Int, count: Int): ByteArray {
    if (count == 1) return byteArrayOf(value.toByte())
    return byteArrayOf((value shr 8).toByte(), value.toByte())
  }

  fun writeChip(block: Int, address: Int, value: Int, count: Int) {
    usb.send(address, (block shl 8) or 0x10, bytesOf(value, count))
  }

  fun write(page: Int, address: Int, value: Int, count: Int) {
    usb.send((address shl 8) or 0x20, 0x10 or page, bytesOf(value, count))
    usb.ask((0x01 shl 8) or 0x20, 0x0a, 1)  // The chip wants a read after every write
  }

  fun writeBus(address: Int, data: ByteArray) {
    usb.send(address, (BUS_BLOCK shl 8) or 0x10, data)
  }

  fun readBus(address: Int, count: Int): ByteArray {
    return usb.ask(address, BUS_BLOCK shl 8, count)
  }

  fun openBus(open: Boolean) {
    var value = 0x10
    if (open) value = 0x18
    write(1, 0x01, value, 1)
  }

  private fun readSystem(address: Int): Int {
    return usb.ask(address, SYSTEM_BLOCK shl 8, 1)[0].toInt() and 0xff
  }

  fun setPin(pin: Int, on: Boolean) {
    val bit = 1 shl pin
    writeChip(SYSTEM_BLOCK, 0x3004, readSystem(0x3004) and bit.inv(), 1)
    writeChip(SYSTEM_BLOCK, 0x3003, readSystem(0x3003) or bit, 1)
    var pins = readSystem(0x3001) and bit.inv()
    if (on) pins = pins or bit
    writeChip(SYSTEM_BLOCK, 0x3001, pins, 1)
  }

  fun restart() {
    write(1, 0x01, 0x14, 1)
    write(1, 0x01, 0x10, 1)
  }

  fun start() {
    writeChip(USB_BLOCK, 0x2000, 0x09, 1)
    writeChip(USB_BLOCK, 0x2158, 0x0002, 2)
    writeChip(USB_BLOCK, 0x2148, 0x1002, 2)
    writeChip(SYSTEM_BLOCK, 0x300b, 0x22, 1)
    writeChip(SYSTEM_BLOCK, 0x3000, 0xe8, 1)
    restart()
    write(1, 0x15, 0x00, 1)
    write(1, 0x16, 0x0000, 2)
    for (i in 0 until 6) write(1, 0x16 + i, 0x00, 1)
    for (i in SHAPING_FILTER.indices) write(1, 0x1c + i, SHAPING_FILTER[i], 1)
    write(0, 0x19, 0x05, 1)
    write(1, 0x93, 0xf0, 1)
    write(1, 0x94, 0x0f, 1)
    write(1, 0x11, 0x00, 1)
    write(1, 0x04, 0x00, 1)
    write(0, 0x61, 0x60, 1)
    write(0, 0x06, 0x80, 1)
    write(1, 0xb1, 0x1b, 1)
    write(0, 0x0d, 0x83, 1)
  }

  fun expectTuner(middleHz: Int) {
    write(1, 0xb1, 0x1a, 1)  // The tuner hands over one signal, not a pair
    write(0, 0x08, 0x4d, 1)
    setMiddle(middleHz)
    write(1, 0x15, 0x01, 1)  // And it arrives mirrored
  }

  fun setMiddle(hz: Int) {
    val shift = -(hz * 4194304.0 / CRYSTAL_HZ).toInt()
    write(1, 0x19, (shift shr 16) and 0x3f, 1)
    write(1, 0x1a, (shift shr 8) and 0xff, 1)
    write(1, 0x1b, shift and 0xff, 1)
  }

  fun setRate(ratio: Int) {
    write(1, 0x9f, ratio shr 16, 2)
    write(1, 0xa1, ratio and 0xffff, 2)
    write(1, 0x3f, 0x00, 1)
    write(1, 0x3e, 0x00, 1)
    restart()
  }

  fun flush() {
    writeChip(USB_BLOCK, 0x2148, 0x1002, 2)
    writeChip(USB_BLOCK, 0x2148, 0x0000, 2)
  }

  fun stop() {
    writeChip(SYSTEM_BLOCK, 0x3000, 0x20, 1)
  }
}

class Dongle(private val usb: UsbLink) {
  private val chip = Demodulator(usb)
  private val tuner = Tuner(chip)
  private var rate = 0
  private var gain = -1

  fun start(): Boolean {
    chip.start()
    chip.openBus(true)
    if (!tuner.isPresent()) return false
    chip.expectTuner(tuner.middleHz)
    tuner.start()
    chip.openBus(false)
    return true
  }

  fun stop() {
    usb.stopStream()
    chip.openBus(true)
    tuner.sleep()
    chip.openBus(false)
    chip.stop()
  }

  private fun setRate(wanted: Int) {
    if (wanted == rate) return
    rate = wanted
    chip.openBus(true)
    tuner.setWidth(wanted)
    chip.openBus(false)
    chip.setMiddle(tuner.middleHz)
    chip.setRate((CRYSTAL_HZ * 4194304.0 / wanted).toInt() and 0x0ffffffc)
  }

  private fun setGain(tenths: Int) {
    if (tenths == gain) return
    gain = tenths
    chip.openBus(true)
    tuner.setGain(tenths)
  }

  fun tune(hz: Int, rate: Int, gain: Int): Boolean {
    usb.stopStream()
    setRate(rate)
    setGain(gain)
    chip.openBus(true)
    if (!tuner.tune(hz)) return false
    chip.flush()
    usb.startStream()
    read(hz, SETTLE_SECONDS)
    return true
  }

  // Carries on from the last read, so sound can be played without gaps.
  fun read(hz: Int, seconds: Double): Capture {
    val blocks = (rate * seconds / 256).toInt() + 1
    return captureFrom(usb.readStream(blocks * 512), hz, rate, gain)
  }
}
