pluginManagement {
  repositories {
    google { content { includeGroupByRegex("(androidx|com\\.android|com\\.google).*") } }
    mavenCentral()
  }
}

dependencyResolutionManagement {
  repositories {
    google { content { includeGroupByRegex("(androidx|com\\.android|com\\.google).*") } }
    mavenCentral()
  }
}

rootProject.name = "DeviceDetector"
include(":core")   // The driver and every detector, plain Kotlin so it can be tested without a phone
include(":app")     // The screen, and the few lines that need Android
