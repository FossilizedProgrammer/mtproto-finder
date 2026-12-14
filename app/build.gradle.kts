import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// --- ABI selection ---------------------------------------------------------
// build-release.sh passes -Pabi=<variant> so one project can produce a small
// per-architecture APK as well as a universal one.
//   arm64 / arm64-v8a     -> arm64-v8a only
//   armv7 / armeabi-v7a   -> armeabi-v7a only
//   universal             -> every ABI shipped by finderlib.aar
val abiVariant = (project.findProperty("abi") as String?)?.lowercase() ?: "universal"
val abiList = when (abiVariant) {
    "arm64", "arm64-v8a" -> listOf("arm64-v8a")
    "armv7", "arm32", "armeabi-v7a" -> listOf("armeabi-v7a")
    "universal", "all" -> listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    else -> throw GradleException("Unknown -Pabi value '$abiVariant' (use arm64, armv7 or universal)")
}

// --- Release signing -------------------------------------------------------
// build-release.sh creates keystore/release.jks + keystore.properties on the
// first run. Without them the release build stays unsigned instead of failing.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

android {
    namespace = "com.mtprotofinder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mtprotofinder"
        minSdk = 21
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"

        // Ship native libs for the ABIs selected by -Pabi.
        ndk {
            abiFilters += abiList
        }
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(files("libs/finderlib.aar"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
