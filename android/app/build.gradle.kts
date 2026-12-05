import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
}

// The default server address is machine-specific, so it lives in local.properties (not in git).
val localProperties = Properties().apply {
  val file = rootProject.file("local.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}
val defaultServerUrl = localProperties.getProperty("mywisp.serverUrl", "").trim()

android {
  namespace = "io.github.paulimfavarato.mywisp"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }
  defaultConfig {
    applicationId = "io.github.paulimfavarato.mywisp"
    minSdk = 30
    targetSdk = 36
    versionCode = 1
    versionName = "0.1.0"
    buildConfigField("String", "DEFAULT_SERVER_URL", groovy.json.JsonOutput.toJson(defaultServerUrl))
  }
  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    buildConfig = true
  }
}

dependencies {
  testImplementation(libs.junit)
}
