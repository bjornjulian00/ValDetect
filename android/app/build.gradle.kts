buildscript {
  dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }
}

plugins {
  id("com.android.application") version "9.5.0"
  id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

android {
  namespace = "detector.app"
  compileSdk { version = release(37) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "nl.devicedetector"
    minSdk = 37
    targetSdk = 37
    versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
    versionName = "1.$versionCode"
  }

  buildTypes {
    release {
      signingConfig = signingConfigs["debug"]  // A throwaway key, so that any build can be tried on a phone
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro")
    }
  }

  buildFeatures { compose = true }
  testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
  implementation(project(":core"))
  implementation(platform("androidx.compose:compose-bom:2026.11.01"))
  implementation("androidx.compose.material3:material3")
  implementation("androidx.activity:activity-compose:1.13.1")
  testImplementation(kotlin("test-junit", "2.4.21"))
  testImplementation("org.robolectric:robolectric:4.19-beta-1")
  testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
  testImplementation("androidx.test.espresso:espresso-core:3.7.0")  // The one it brings along is too old for Android 17
}

tasks.withType<Test> { systemProperty("roborazzi.test.record", "true") }
