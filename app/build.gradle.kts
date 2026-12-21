plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreFile = rootProject.file(System.getenv("CAMDECK_KEYSTORE") ?: "keystore/camdeck.jks")

android {
    namespace = "app.camdeck"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.camdeck"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0-dev"
        ndk {
            // Galaxy Tab A7 Lite ships a 32-bit or 64-bit userspace depending on build; include both.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("camdeck") {
            if (keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = System.getenv("CAMDECK_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("CAMDECK_KEY_ALIAS") ?: "camdeck"
                keyPassword = System.getenv("CAMDECK_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystoreFile.exists()) signingConfigs.getByName("camdeck") else signingConfigs.getByName("debug")
        }
        debug {
            if (keystoreFile.exists()) signingConfig = signingConfigs.getByName("camdeck")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Review CI-2: lint runs in CI as its own step (`:app:lintRelease`). Problems that were already in the code are listed in
    // lint-baseline.xml and don't fail the build; a new lint error does. Lint still doesn't run inside assembleRelease
    // (checkReleaseBuilds = false), so a local build is never held up by it.
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkReleaseBuilds = false
        xmlReport = true
        xmlOutput = file("build/reports/lint/lint-release.xml")
        htmlReport = true
        htmlOutput = file("build/reports/lint/lint-release.html")
    }

    packaging {
        jniLibs {
            // Store native libs compressed: smaller APK download for the large libVLC binaries.
            useLegacyPackaging = true
        }
        resources {
            // Duplicate metadata files from Bouncy Castle and other Java libraries used by smbj.
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Invitation scanner: reads camera/gallery EXIF orientation (JPEG and HEIC) to turn photos upright
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // Invitation scanner: camera inside the app (front camera first)
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")

    // Video engines (open source, not rebuilt here)
    implementation("org.videolan.android:libvlc-all:3.7.8")          // LGPL-2.1
    implementation("androidx.media3:media3-exoplayer:1.11.1")        // Apache-2.0
    implementation("androidx.media3:media3-exoplayer-rtsp:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    // Music: play / pause / skip from Bluetooth speakers and headphones
    implementation("androidx.media3:media3-session:1.11.1")

    // Music from network shares: SMB2/SMB3 client (github.com/hierynomus/smbj)
    implementation("com.hierynomus:smbj:0.15.0")                     // Apache-2.0

    // Zemer copy, optional "Convert to MP3": the LAME MP3 encoder (wrapper from JitPack, see settings.gradle.kts). Its classes are
    // reached by name at run time (music/Mp3Convert.kt), so the app still builds and runs if it is ever removed; the copy then keeps
    // the original files. The wrapper also asks for the old Android support libraries (26.1.0), which clash with AndroidX
    // (duplicate classes, build failure #271); the encoder itself (AndroidLame, LameBuilder and the native library) doesn't use them.
    implementation("com.github.naman14:TAndroidLame:1.1") {          // LAME: LGPL
        exclude(group = "com.android.support")
    }

    // UniFi detections (optional): WebSocket + HTTPS client for the console's local Protect API
    implementation("com.squareup.okhttp3:okhttp:4.12.0")             // Apache-2.0

    // Photos: optional on-tablet photo check. Bundled model (works offline, no Google Play services download).
    // Its automatic start-up is removed in the manifest, so it only runs when the check is switched on.
    implementation("com.google.mlkit:image-labeling:17.0.9")
    // Invitation scanner TEST: read English invitations on the tablet (Latin script only, bundled model).
    // Only runs when the test reader is switched on in Settings and chosen in the camera (Aa).
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
