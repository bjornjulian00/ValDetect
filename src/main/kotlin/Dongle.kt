package nl.valdetect

// The driver of the RTL-SDR Blog V4. The register values, and the order they are written in, come from the maker's own
// driver: https://github.com/rtlsdrblog/rtl-sdr-blog

const val CRYSTAL_HZ = 28_800_000
const val SETTLE_SECONDS = 0.01
const val USB_BLOCK = 1
const val SYSTEM_BLOCK = 2
const val BUS_BLOCK = 6
const val SHIFTER_PIN = 1 shl 5  // Low turns on the part that moves short wave up, which we never use

const val TUNER_ADDRESS = 0x74
const val TUNER_REPLY = 0x96
const val FIRST_REGISTER = 5
const val LONGEST_WRITE = 7
const val VCO_LOWEST_KHZ = 1_770_000L
const val UHF_FROM_HZ = 250_000_000
const val LOW_CORNER_HZ = 350_000  // The two high pass corners of the tuner's channel filter
const val HIGH_CORNER_HZ = 380_000
val LOW_PASS_HZ = listOf(1_700_000, 1_600_000, 1_550_000, 1_450_000, 1_200_000, 900_000, 700_000, 550_000, 450_000, 350_000)

val SHAPING_FILTER = listOf(  // The chip's own low pass filter, already packed the way it wants it
  0xca, 0xdc, 0xd7, 0xd8, 0xe0, 0xf2, 0x0e, 0x35, 0x06, 0x50, 0x9c, 0x0d, 0x71, 0x11, 0x14, 0x71, 0x74, 0x19, 0x41, 0xa5)

val CHIP_SETTINGS = listOf(  // Page and address together, and what goes there. The tuner hands over one mirrored signal, not a pair.
  0x019 to 0x05, 0x193 to 0xf0, 0x194 to 0x0f, 0x111 to 0x00, 0x104 to 0x00, 0x061 to 0x60, 0x006 to 0x80, 0x1b1 to 0x1a, 0x00d to 0x83,
  0x008 to 0x4d, 0x115 to 0x01)

val START_REGISTERS = listOf(
  0x83, 0x30, 0x75, 0xc0, 0x40, 0xd6, 0x6c, 0xf5, 0x63, 0x75, 0x68, 0x6c, 0x83, 0x80, 0x00,
  0x0f, 0x00, 0xc0, 0x30, 0x48, 0xcc, 0x60, 0x00, 0x54, 0xae, 0x4a, 0xc0)

val TUNER_SETTINGS = listOf(  // Register, value, and which of its bits to change
  Triple(0x0b, 0x6b, 0xef), Triple(0x07, 0x00, 0x80), Triple(0x06, 0x30, 0x30), Triple(0x1e, 0x60, 0x60), Triple(0x05, 0x80, 0x80),
  Triple(0x1f, 0x00, 0x80), Triple(0x0f, 0x00, 0x80), Triple(0x19, 0x60, 0x60), Triple(0x1d, 0xe5, 0xc7), Triple(0x1c, 0x24, 0xf8),
  Triple(0x0d, 0x53, 0xff), Triple(0x0e, 0x75, 0xff), Triple(0x05, 0x00, 0x60), Triple(0x06, 0x00, 0x08), Triple(0x11, 0x38, 0x38),
  Triple(0x17, 0xa0, 0x30), Triple(0x0a, 0x40, 0x60), Triple(0x1d, 0x00, 0x38), Triple(0x1c, 0x00, 0x04), Triple(0x06, 0x00, 0x40),
  Triple(0x1a, 0x30, 0x30), Triple(0x1d, 0x18, 0x38), Triple(0x1c, 0x24, 0x04), Triple(0x1e, 0x0e, 0x1f), Triple(0x1a, 0x20, 0x30))

val SLEEP_REGISTERS = listOf(
  0x06 to 0xb1, 0x05 to 0xa0, 0x07 to 0x3a, 0x08 to 0x40, 0x09 to 0xc0, 0x0a to 0x36, 0x0c to 0x35, 0x0f to 0x68, 0x11 to 0x03,
  0x17 to 0xf4, 0x19 to 0x0c)

val BAND_FILTERS = listOf(75 to 0x44, 90 to 0x34, 110 to 0x24, 140 to 0x14, 180 to 0x13, 250 to 0x11, 280 to 0x00)  // From so many MHz

val AERIAL_STEPS = listOf(9, 13, 40, 38, 13, 31, 22, 26, 31, 26, 14, 19, 5, 35, 13)  // What each gain step adds, in tenths of a dB
val MIXER_STEPS = listOf(5, 10, 10, 19, 9, 10, 25, 17, 10, 8, 16, 13, 6, 3, -8)

interface UsbLink {
  fun send(value: Int, index: Int, data: ByteArray)
  fun ask(value: Int, index: Int, count: Int): ByteArray
  fun startStream()
  fun readStream(bytes: Int): ByteArray  // Without gaps since the start
  fun stopStream()
}

class DongleLost : Exception("The dongle stopped answering")

class Dongle(private val usb: UsbLink) {
  private val chip = Chip(usb)
  private val tuner = Tuner(chip)
  private var rate = 0
  private var gain = -1

  fun start(): Boolean {
    chip.start()
    chip.openBus(true)
    if (!tuner.isPresent()) return false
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

  fun tune(hz: Int, rate: Int, gain: Int): Boolean {
    usb.stopStream()
    if (rate != this.rate) setRate(rate)
    chip.openBus(true)
    if (gain != this.gain) tuner.setGain(gain)
    this.gain = gain
    if (!tuner.tune(hz)) return false
    chip.flush()
    usb.startStream()
    read(hz, SETTLE_SECONDS)
    return true
  }

  private fun setRate(rate: Int) {
    this.rate = rate
    chip.openBus(true)
    tuner.setWidth(rate)
    chip.openBus(false)
    chip.setMiddle(tuner.middleHz)
    chip.setRate(rate)
  }

  // Carries on from the last read, so sound can be played without gaps.
  fun read(hz: Int, seconds: Double): Capture {
    val blocks = (rate * seconds / 256).toInt() + 1
    return captureFrom(usb.readStream(blocks * 512), hz, rate, gain)
  }
}

// The RTL2832U, which digitises what the tuner hears and sends it over USB.
class Chip(private val usb: UsbLink) {
  private fun bytesOf(value: Int, count: Int) = ByteArray(count) { (value shr 8 * (count - 1 - it)).toByte() }

  private fun writeBlock(block: Int, address: Int, value: Int, count: Int = 1) {
    usb.send(address, (block shl 8) or 0x10, bytesOf(value, count))
  }

  private fun write(page: Int, address: Int, value: Int, count: Int = 1) {
    usb.send((address shl 8) or 0x20, 0x10 or page, bytesOf(value, count))
    usb.ask(0x0120, 0x0a, 1)  // The chip wants a read after every write
  }

  fun writeBus(address: Int, data: ByteArray) = usb.send(address, (BUS_BLOCK shl 8) or 0x10, data)

  fun readBus(address: Int, count: Int) = usb.ask(address, BUS_BLOCK shl 8, count)

  fun openBus(open: Boolean) = write(1, 0x01, if (open) 0x18 else 0x10)

  fun start() {
    writeBlock(USB_BLOCK, 0x2000, 0x09)
    writeBlock(USB_BLOCK, 0x2158, 0x0002, 2)
    writeBlock(USB_BLOCK, 0x2148, 0x1002, 2)
    writeBlock(SYSTEM_BLOCK, 0x300b, 0x22)
    writeBlock(SYSTEM_BLOCK, 0x3000, 0xe8)
    restart()
    for (address in 0x15..0x1b) write(1, address, 0x00)
    for (n in SHAPING_FILTER.indices) write(1, 0x1c + n, SHAPING_FILTER[n])
    for ((place, value) in CHIP_SETTINGS) write(place shr 8, place and 0xff, value)
    raiseShifterPin()
  }

  fun stop() = writeBlock(SYSTEM_BLOCK, 0x3000, 0x20)

  fun setMiddle(hz: Int) {
    val shift = -(hz * 4194304.0 / CRYSTAL_HZ).toInt()
    write(1, 0x19, (shift shr 16) and 0x3f)
    write(1, 0x1a, (shift shr 8) and 0xff)
    write(1, 0x1b, shift and 0xff)
  }

  fun setRate(rate: Int) {
    val ratio = (CRYSTAL_HZ * 4194304.0 / rate).toInt() and 0x0ffffffc
    write(1, 0x9f, ratio shr 16, 2)
    write(1, 0xa1, ratio and 0xffff, 2)
    write(1, 0x3f, 0x00)
    write(1, 0x3e, 0x00)
    restart()
  }

  fun flush() {
    writeBlock(USB_BLOCK, 0x2148, 0x1002, 2)
    writeBlock(USB_BLOCK, 0x2148, 0x0000, 2)
  }

  private fun restart() {
    write(1, 0x01, 0x14)
    write(1, 0x01, 0x10)
  }

  private fun raiseShifterPin() {
    fun read(address: Int) = usb.ask(address, SYSTEM_BLOCK shl 8, 1)[0].toInt() and 0xff
    writeBlock(SYSTEM_BLOCK, 0x3004, read(0x3004) and SHIFTER_PIN.inv())
    writeBlock(SYSTEM_BLOCK, 0x3003, read(0x3003) or SHIFTER_PIN)
    writeBlock(SYSTEM_BLOCK, 0x3001, read(0x3001) or SHIFTER_PIN)
  }
}

// The R828D, which picks one band out of the air and moves it down to where the chip can follow.
class Tuner(private val chip: Chip) {
  private val registers = IntArray(32)  // What we last wrote to each register, as they cannot be read back
  var middleHz = 0
    private set

  private fun write(first: Int, values: List<Int>) {
    for ((n, value) in values.withIndex()) registers[first + n] = value
    for (n in values.indices step LONGEST_WRITE) {
      val part = listOf(first + n) + values.drop(n).take(LONGEST_WRITE)
      chip.writeBus(TUNER_ADDRESS, ByteArray(part.size) { part[it].toByte() })
    }
  }

  private fun change(register: Int, value: Int, mask: Int = 0xff) {
    write(register, listOf(registers[register] and mask.inv() or (value and mask)))
  }

  private fun read(count: Int): List<Int> {
    chip.writeBus(TUNER_ADDRESS, byteArrayOf(0))
    return chip.readBus(TUNER_ADDRESS, count).map { Integer.reverse(it.toInt()) ushr 24 }  // It sends its bits backwards
  }

  fun isPresent() = read(1)[0] == TUNER_REPLY

  fun start() {
    write(FIRST_REGISTER, START_REGISTERS)
    change(0x0c, 0x00, 0x0f)
    change(0x13, 0x31, 0x3f)
    change(0x1d, 0x00, 0x38)
    change(0x0a, 0x10 or calibrateFilter(), 0x1f)
    for ((register, value, mask) in TUNER_SETTINGS) change(register, value, mask)
  }

  private fun calibrateFilter(): Int {
    repeat(2) {
      change(0x0b, 0x6b, 0x60)
      change(0x0f, 0x04, 0x04)
      change(0x10, 0x00, 0x03)
      setOscillator(56_000_000)
      change(0x0b, 0x10, 0x10)
      change(0x0b, 0x00, 0x10)
      change(0x0f, 0x00, 0x04)
      val code = read(5)[4] and 0x0f
      if (code in 1..14) return code
    }
    return 0
  }

  fun sleep() {
    for ((register, value) in SLEEP_REGISTERS) change(register, value)
  }

  fun tune(hz: Int): Boolean {
    setFilter((hz + middleHz) / 1_000_000)
    change(0x0c, 0x08, 0x9f)
    if (!setOscillator(hz + middleHz)) return false
    val isBroadcast = hz in 85_000_000..112_000_000 || hz in 172_000_000..242_000_000
    change(0x17, if (isBroadcast) 0x00 else 0x08, 0x08)  // Keeps the loud broadcasts out of the other bands
    change(0x05, if (hz < UHF_FROM_HZ) 0x60 else 0x00, 0x60)
    return true
  }

  private fun setFilter(mhz: Int) {
    change(0x1a, if (mhz < 310) 0x02 else if (mhz < 588) 0x41 else 0x40, 0xc3)
    change(0x1b, BAND_FILTERS.last { (from, _) -> mhz >= from }.second)
    change(0x10, 0x00, 0x0b)
    change(0x08, 0x00, 0x3f)
    change(0x09, 0x00, 0x3f)
  }

  private fun setOscillator(hz: Int): Boolean {
    change(0x10, 0x00, 0x10)
    change(0x1a, 0x00, 0x0c)
    change(0x12, 0x06)

    val khz = (hz + 500L) / 1000
    val doublings = (1..5).firstOrNull { khz shl it >= VCO_LOWEST_KHZ } ?: 6  // The oscillator runs that much faster than we want
    val fineTune = (read(5)[4] and 0x30) shr 4  // The chip says if it would like the next one along
    change(0x10, (doublings - fineTune.coerceAtMost(2)) shl 5, 0xe0)

    val fast = hz.toLong() shl doublings
    val whole = (fast / (2 * CRYSTAL_HZ)).toInt()
    val rest = (fast % (2 * CRYSTAL_HZ) / 1000).toInt()
    if (whole !in 13..127) return false
    change(0x14, (whole - 13) / 4 + ((whole - 13) % 4 shl 6))
    change(0x12, if (rest == 0) 0x08 else 0x00, 0x18)
    val fraction = fractionBits(rest)
    change(0x16, fraction shr 8)
    change(0x15, fraction and 0xff)
    if (!isSettled()) change(0x12, 0x06)
    if (!isSettled()) return false
    change(0x1a, 0x08, 0x08)
    return true
  }

  private fun isSettled() = read(3)[2] and 0x40 != 0

  private fun fractionBits(restKhz: Int): Int {
    var rest = restKhz
    var bits = 0
    for (n in 1..15) {
      val step = (2 * CRYSTAL_HZ / 1000) shr n
      if (rest <= step) continue
      bits = bits or (0x10000 shr n)
      rest = rest - step
    }
    return bits
  }

  // Closes the tuner's own filter around what we sample, and puts the middle of that where the filter is.
  fun setWidth(width: Int) {
    val high = if (width > LOW_PASS_HZ[0] + LOW_CORNER_HZ) HIGH_CORNER_HZ else 0
    val low = if (width - high > LOW_PASS_HZ[0]) LOW_CORNER_HZ else 0
    val choice = LOW_PASS_HZ.indexOfLast { it >= width - high - low }
    middleHz = 2_300_000 + high + low - (high + low + LOW_PASS_HZ[choice]) / 2
    change(0x0a, 0x00, 0x10)
    change(0x0b, 0x80 or (if (high == 0) 0x20 else 0) or (if (low == 0) 0x40 else 0) or (15 - choice), 0xef)
  }

  // The amplifiers for the aerial and the mixer go up in turn.
  fun setGain(tenths: Int) {
    change(0x05, 0x10, 0x10)
    change(0x07, 0x00, 0x10)
    change(0x0c, 0x08, 0x9f)
    var steps = 0
    var total = 0
    while (total < tenths && steps < 30) {
      total = total + (if (steps % 2 == 0) AERIAL_STEPS else MIXER_STEPS)[steps / 2]
      steps = steps + 1
    }
    change(0x05, (steps + 1) / 2, 0x0f)
    change(0x07, steps / 2, 0x0f)
  }
}
