plugins {
  kotlin("jvm") version "2.4.21"
  application
}

kotlin {
  compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
}

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

application { mainClass = "detector.ScannerKt" }

dependencies { testImplementation(kotlin("test")) }

tasks.test {
  useJUnitPlatform()
  maxHeapSize = "3g"
}
