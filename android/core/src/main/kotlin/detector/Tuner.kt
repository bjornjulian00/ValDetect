package detector

// The R828D tuner inside the RTL-SDR Blog V4. The register values and the order they are written in come
// from the maker's own driver, https://github.com/rtlsdrblog/rtl-sdr-blog

const val CRYSTAL_HZ = 28_800_000
const val TUNER_ADDRESS = 0x74
const val FIRST_REGISTER = 5
const val LONGEST_WRITE = 7
const val VCO_LOWEST_KHZ = 1_770_000L
const val LOWEST_FILTER_HZ = 350_000  // The two high pass corners of the tuner's channel filter
const val SECOND_FILTER_HZ = 380_000
const val HF_BELOW_HZ = 28_800_000  // Below this the dongle shifts everything up before the tuner
const val UHF_FROM_HZ = 250_000_000

val START_REGISTERS = intArrayOf(
  0x83, 0x30, 0x75, 0xc0, 0x40, 0xd6, 0x6c, 0xf5, 0x63, 0x75, 0x68, 0x6c, 0x83, 0x80, 0x00,
  0x0f, 0x00, 0xc0, 0x30, 0x48, 0xcc, 0x60, 0x00, 0x54, 0xae, 0x4a, 0xc0)

val FILTER_FROM_MHZ = intArrayOf(0, 50, 55, 60, 65, 70, 75, 90, 110, 140, 180, 250, 280)
val FILTER_SETTING = intArrayOf(0xdf, 0xbe, 0x8b, 0x7b, 0x69, 0x58, 0x44, 0x34, 0x24, 0x14, 0x13, 0x11, 0x00)

val LOW_PASS_HZ = intArrayOf(1_700_000, 1_600_000, 1_550_000, 1_450_000, 1_200_000, 900_000, 700_000, 550_000, 450_000, 350_000)

val AERIAL_STEPS = intArrayOf(0, 9, 13, 40, 38, 13, 31, 22, 26, 31, 26, 14, 19, 5, 35, 13)  // What each gain step adds, in tenths of a dB
val MIXER_STEPS = intArrayOf(0, 5, 10, 10, 19, 9, 10, 25, 17, 10, 8, 16, 13, 6, 3, -8)

enum class Input { NONE, HF, VHF, UHF }

class Tuner(private val chip: Demodulator) {
  private val registers = IntArray(32)  // What we last wrote to each register, as they cannot be read back
  private var input = Input.NONE
  var middleHz = 3_570_000

  private fun writeFrom(first: Int, values: IntArray) {
    var at = 0
    while (at < values.size) {
      val size = minOf(LONGEST_WRITE, values.size - at)
      val message = ByteArray(size + 1)
      message[0] = (first + at).toByte()
      for (i in 0 until size) {
        message[i + 1] = values[at + i].toByte()
        registers[first + at + i] = values[at + i]
      }
      chip.writeBus(TUNER_ADDRESS, message)
      at = at + size
    }
  }

  private fun write(register: Int, value: Int) {
    writeFrom(register, intArrayOf(value))
  }

  private fun change(register: Int, value: Int, mask: Int) {
    val kept = registers[register] and mask.inv() and 0xff
    write(register, kept or (value and mask))
  }

  private fun read(count: Int): IntArray {
    chip.writeBus(TUNER_ADDRESS, byteArrayOf(0))
    val answer = chip.readBus(TUNER_ADDRESS, count)
    val values = IntArray(count)
    for (i in 0 until count) values[i] = Integer.reverse(answer[i].toInt()) ushr 24  // The tuner sends its bits backwards
    return values
  }

  fun isPresent(): Boolean {
    chip.writeBus(TUNER_ADDRESS, byteArrayOf(0))
    return chip.readBus(TUNER_ADDRESS, 1)[0].toInt() == 0x69
  }

  fun start() {
    writeFrom(FIRST_REGISTER, START_REGISTERS)
    change(0x0c, 0x00, 0x0f)
    change(0x13, 49, 0x3f)
    change(0x1d, 0x00, 0x38)
    val filterCode = calibrateFilter()
    change(0x0a, 0x10 or filterCode, 0x1f)
    change(0x0b, 0x6b, 0xef)
    change(0x07, 0x00, 0x80)
    change(0x06, 0x30, 0x30)
    change(0x1e, 0x60, 0x60)
    change(0x05, 0x80, 0x80)
    change(0x1f, 0x00, 0x80)
    change(0x0f, 0x00, 0x80)
    change(0x19, 0x60, 0x60)
    startAmplifiers()
  }

  private fun calibrateFilter(): Int {
    var code = 0
    for (attempt in 1..2) {
      change(0x0b, 0x6b, 0x60)
      change(0x0f, 0x04, 0x04)
      change(0x10, 0x00, 0x03)
      setOscillator(56_000_000)
      change(0x0b, 0x10, 0x10)
      change(0x0b, 0x00, 0x10)
      change(0x0f, 0x00, 0x04)
      code = read(5)[4] and 0x0f
      if (code != 0 && code != 0x0f) return code
    }
    if (code == 0x0f) return 0
    return code
  }

  private fun startAmplifiers() {
    change(0x1d, 0xe5, 0xc7)
    change(0x1c, 0x24, 0xf8)
    write(0x0d, 0x53)
    write(0x0e, 0x75)
    change(0x05, 0x00, 0x60)
    change(0x06, 0x00, 0x08)
    change(0x11, 0x38, 0x38)
    change(0x17, 0xa0, 0x30)
    change(0x0a, 0x40, 0x60)
    change(0x1d, 0x00, 0x38)
    change(0x1c, 0x00, 0x04)
    change(0x06, 0x00, 0x40)
    change(0x1a, 0x30, 0x30)
    change(0x1d, 0x18, 0x38)
    change(0x1c, 0x24, 0x04)
    change(0x1e, 14, 0x1f)
    change(0x1a, 0x20, 0x30)
  }

  fun sleep() {
    val registers = intArrayOf(0x06, 0x05, 0x07, 0x08, 0x09, 0x0a, 0x0c, 0x0f, 0x11, 0x17, 0x19)
    val values = intArrayOf(0xb1, 0xa0, 0x3a, 0x40, 0xc0, 0x36, 0x35, 0x68, 0x03, 0xf4, 0x0c)
    for (i in registers.indices) write(registers[i], values[i])
  }

  fun tune(hz: Int): Boolean {
    var shifted = hz
    if (hz < HF_BELOW_HZ) shifted = hz + CRYSTAL_HZ
    val oscillator = shifted + middleHz
    setFilter(oscillator)
    change(0x0c, 0x08, 0x9f)
    if (!setOscillator(oscillator)) return false
    setNotch(hz)
    setInput(hz)
    return true
  }

  private fun setFilter(hz: Int) {
    val mhz = hz / 1_000_000
    var band = 0
    while (band < FILTER_FROM_MHZ.size - 1 && mhz >= FILTER_FROM_MHZ[band + 1]) band = band + 1
    var openDrain = 0x00
    if (mhz < 75) openDrain = 0x08
    var route = 0x02
    if (mhz >= 310) route = 0x41
    if (mhz >= 588) route = 0x40
    change(0x17, openDrain, 0x08)
    change(0x1a, route, 0xc3)
    write(0x1b, FILTER_SETTING[band])
    change(0x10, 0x00, 0x0b)
    change(0x08, 0x00, 0x3f)
    change(0x09, 0x00, 0x3f)
  }

  private fun setOscillator(hz: Int): Boolean {
    change(0x10, 0x00, 0x10)
    change(0x1a, 0x00, 0x0c)
    change(0x12, 0x06, 0xff)

    var divider = 2  // The oscillator runs this many times faster than we want
    var dividerCode = 0
    val khz = (hz + 500L) / 1000
    while (khz * divider < VCO_LOWEST_KHZ && divider < 64) {
      divider = divider * 2
      dividerCode = dividerCode + 1
    }
    val fineTune = (read(5)[4] and 0x30) shr 4  // The chip says if it would like the next one along
    if (fineTune > 1) dividerCode = dividerCode - 1
    if (fineTune < 1) dividerCode = dividerCode + 1
    change(0x10, dividerCode shl 5, 0xe0)

    val fast = hz.toLong() * divider
    val whole = (fast / (2L * CRYSTAL_HZ)).toInt()
    val rest = ((fast - 2L * CRYSTAL_HZ * whole) / 1000).toInt()
    if (whole < 13 || whole > 127) return false
    val coarse = (whole - 13) / 4
    write(0x14, coarse + ((whole - 13 - 4 * coarse) shl 6))
    var fractionOff = 0x00
    if (rest == 0) fractionOff = 0x08
    change(0x12, fractionOff, 0x18)
    val fraction = fractionBits(rest)
    write(0x16, fraction shr 8)
    write(0x15, fraction and 0xff)

    if (!isSettled()) {
      change(0x12, 0x06, 0xff)
      if (!isSettled()) return false
    }
    change(0x1a, 0x08, 0x08)
    return true
  }

  private fun isSettled(): Boolean {
    return read(3)[2] and 0x40 != 0
  }

  private fun fractionBits(restKhz: Int): Int {
    val stepKhz = 2 * (CRYSTAL_HZ / 1000)
    var rest = restKhz
    var bits = 0
    var half = 2
    while (rest > 1) {
      if (rest > stepKhz / half) {
        bits = bits + 32768 / (half / 2)
        rest = rest - stepKhz / half
        if (half >= 0x8000) break
      }
      half = half * 2
    }
    return bits
  }

  private fun setNotch(hz: Int) {
    var notch = 0x08
    if (hz <= 2_200_000) notch = 0x00
    if (hz in 85_000_000..112_000_000) notch = 0x00
    if (hz in 172_000_000..242_000_000) notch = 0x00
    change(0x17, notch, 0x08)
  }

  private fun setInput(hz: Int) {
    var wanted = Input.VHF
    if (hz <= HF_BELOW_HZ) wanted = Input.HF
    if (hz >= UHF_FROM_HZ) wanted = Input.UHF
    if (wanted == Input.HF) {
      change(0x1a, 0x40, 0xc3)
      write(0x1b, 0x00)
    }
    if (wanted == input) return
    input = wanted
    var second = 0x00
    if (wanted == Input.HF) second = 0x08
    change(0x06, second, 0x08)
    chip.setPin(5, wanted != Input.HF)  // Power to the shifter, on when the pin is low
    var first = 0x00
    if (wanted == Input.VHF) first = 0x40
    change(0x05, first, 0x40)
    var third = 0x20
    if (wanted == Input.UHF) third = 0x00
    change(0x05, third, 0x20)
  }

  fun setWidth(widthHz: Int) {
    var width = widthHz
    var wide = 0x10
    var code = 0x6b
    middleHz = 3_570_000
    if (width <= LOW_PASS_HZ[0] + LOWEST_FILTER_HZ + SECOND_FILTER_HZ) {
      wide = 0x00
      code = 0x80
      middleHz = 2_300_000
      var total = 0
      if (width > LOW_PASS_HZ[0] + LOWEST_FILTER_HZ) {  // Open both high pass corners
        width = width - SECOND_FILTER_HZ
        middleHz = middleHz + SECOND_FILTER_HZ
        total = total + SECOND_FILTER_HZ
      } else {
        code = code or 0x20
      }
      if (width > LOW_PASS_HZ[0]) {
        width = width - LOWEST_FILTER_HZ
        middleHz = middleHz + LOWEST_FILTER_HZ
        total = total + LOWEST_FILTER_HZ
      } else {
        code = code or 0x40
      }
      var choice = 0
      while (choice < LOW_PASS_HZ.size - 1 && width <= LOW_PASS_HZ[choice + 1]) choice = choice + 1
      code = code or (15 - choice)
      total = total + LOW_PASS_HZ[choice]
      middleHz = middleHz - total / 2
    }
    change(0x0a, wide, 0x10)
    change(0x0b, code, 0xef)
  }

  fun setGain(tenths: Int) {
    change(0x05, 0x10, 0x10)
    change(0x07, 0x00, 0x10)
    read(4)
    change(0x0c, 0x08, 0x9f)
    var total = 0
    var aerial = 0
    var mixer = 0
    while (total < tenths && aerial < 15) {
      aerial = aerial + 1
      total = total + AERIAL_STEPS[aerial]
      if (total >= tenths) break
      mixer = mixer + 1
      total = total + MIXER_STEPS[mixer]
    }
    change(0x05, aerial, 0x0f)
    change(0x07, mixer, 0x0f)
  }
}
