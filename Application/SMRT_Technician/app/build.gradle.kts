import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Connection settings live in ../smrt.properties (git-ignored).
val smrt = Properties().apply {
    val f = rootProject.file("smrt.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun cfg(key: String, default: String = ""): String = smrt.getProperty(key, default).trim()
val DEFAULT_MQTT_URI = "tcp://test.mosquitto.org:1883"
val DEFAULT_MQTT_PREFIX = "smrt-2d736b85"
val mqttUriRaw: String = cfg("MQTT_URI")
fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.smrt.technician"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.smrt.technician"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "2.1"

        buildConfigField("String", "NEON_HOST", q(cfg("NEON_HOST")))
        buildConfigField("String", "NEON_DB", q(cfg("NEON_DB")))
        buildConfigField("String", "NEON_USER", q(cfg("NEON_USER")))
        buildConfigField("String", "NEON_PASSWORD", q(cfg("NEON_PASSWORD")))
        buildConfigField("String", "S3_ENDPOINT", q(cfg("S3_ENDPOINT")))
        buildConfigField("String", "S3_REGION", q(cfg("S3_REGION", "ap-southeast-1")))
        buildConfigField("String", "S3_BUCKET", q(cfg("S3_BUCKET", "assets")))
        buildConfigField("String", "S3_ACCESS_KEY", q(cfg("S3_ACCESS_KEY")))
        buildConfigField("String", "S3_SECRET_KEY", q(cfg("S3_SECRET_KEY")))
        // Eclipse's free public Mosquitto broker. If smrt.properties has no real MQTT_URI (blank, or the
        // old "your-broker" placeholder) these built-in defaults are used, so no editing is ever needed.
        val usePublicBroker = mqttUriRaw.isBlank() || mqttUriRaw.contains("your-broker")
        buildConfigField("String", "MQTT_URI", q(if (usePublicBroker) DEFAULT_MQTT_URI else mqttUriRaw))
        buildConfigField("String", "MQTT_USER", q(if (usePublicBroker) "" else cfg("MQTT_USER")))
        buildConfigField("String", "MQTT_PASSWORD", q(if (usePublicBroker) "" else cfg("MQTT_PASSWORD")))
        buildConfigField(
            "String", "MQTT_TOPIC_PREFIX",
            q(if (usePublicBroker) DEFAULT_MQTT_PREFIX else cfg("MQTT_TOPIC_PREFIX", DEFAULT_MQTT_PREFIX)),
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // MQTT client (pure Java, no native code)
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")

    // Camera (plate & odometer photos).
    // 1.4.0+ ships a 16 KB-aligned native library; 1.3.x triggers Android's
    // "This app isn't 16 KB compatible" warning on newer phones.
    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
}
