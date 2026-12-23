package detector

import java.io.File
import kotlin.system.exitProcess

// Runs the detectors over a recording from rtl_sdr or rtl_433:
//   ./gradlew :core:run --args="recording.cu8 868900000 1600000"
fun main(args: Array<String>) {
  if (args.size != 3) {
    println("Give a file, the frequency it was recorded on and its sample rate")
    exitProcess(1)
  }
  val capture = captureFrom(File(args[0]).readBytes(), args[1].toInt(), args[2].toInt(), 0)
  for (detector in STOPS.flatMap { it.detectors }.distinct()) {
    for (sighting in detector.detect(capture)) {
      println("${detector.group}: ${sighting.name}, ${sighting.where}, ${sighting.level} dB, ${sighting.facts}")
    }
  }
}
