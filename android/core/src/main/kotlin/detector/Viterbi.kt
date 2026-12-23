package detector

const val UNKNOWN = -1

// Undoes a convolutional code: of every message that could have been sent, picks the one closest to what arrived.
// Each code is a mask over the newest bit and the ones before it, newest lowest. The message must end in zeros.
fun mostLikely(received: IntArray, codes: IntArray): IntArray {
  val memory = 31 - Integer.numberOfLeadingZeros(codes.max())
  val states = 1 shl memory
  val steps = received.size / codes.size
  var errors = IntArray(states) { if (it == 0) 0 else 1_000_000 }
  val cameFrom = Array(steps) { IntArray(states) }

  for (step in 0 until steps) {
    val next = IntArray(states) { Int.MAX_VALUE }
    for (state in 0 until states) {
      for (bit in 0..1) {
        val history = (state shl 1) or bit
        var cost = errors[state]
        for (n in codes.indices) {
          val arrived = received[step * codes.size + n]
          if (arrived != UNKNOWN && arrived != (Integer.bitCount(history and codes[n]) and 1)) cost = cost + 1
        }
        val after = history and (states - 1)
        if (cost >= next[after]) continue
        next[after] = cost
        cameFrom[step][after] = state
      }
    }
    errors = next
  }

  val message = IntArray(steps)
  var state = 0
  for (step in steps - 1 downTo 0) {
    message[step] = state and 1
    state = cameFrom[step][state]
  }
  return message
}

fun convolve(bits: IntArray, codes: IntArray): IntArray {
  val out = IntArray(bits.size * codes.size)
  var history = 0
  for (n in bits.indices) {
    history = (history shl 1) or bits[n]
    for (k in codes.indices) out[n * codes.size + k] = Integer.bitCount(history and codes[k]) and 1
  }
  return out
}
