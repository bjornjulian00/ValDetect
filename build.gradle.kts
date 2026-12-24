buildscript {
  dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}

plugins {
  id("com.android.application") version "9.5.3"
  id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

android {
  namespace = "nl.valdetect"  // Also what Android knows the app by, so it can't change any more
  compileSdk { version = release(37) { minorApiLevel = 2 } }

  defaultConfig {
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
  testOptions.unitTests {
    isIncludeAndroidResources = true
    all { it.maxHeapSize = "3g" }
  }
}

dependencies {
  implementation(platform("androidx.compose:compose-bom:2026.12.00"))
  implementation("androidx.compose.material3:material3")
  implementation("androidx.activity:activity-compose:1.13.1")
  testImplementation(kotlin("test-junit", "2.5.0"))
  testImplementation("androidx.compose.ui:ui-test-junit4")
  testImplementation("androidx.test.espresso:espresso-core:3.7.0")  // The one it brings along is too old for Android 17
  testImplementation("org.robolectric:robolectric:4.19-beta-1")
}
