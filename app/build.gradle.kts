import java.util.Properties

plugins {
    id("com.android.application") version "8.2.0"
    id("org.jetbrains.kotlin.android") version "1.9.0"
    id("org.jetbrains.kotlin.kapt") version "1.9.0"
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

fun resolveGithubOwnerRepo(): Pair<String, String> {
    return try {
        val cfg = rootProject.file(".git/config")
        if (cfg.exists()) {
            val match = Regex("""github\.com[:/]([^/\s]+)/([^\s/.]+)(?:\.git)?""")
                .find(cfg.readText())
            if (match != null) {
                return match.groupValues[1] to match.groupValues[2]
            }
        }
        "MrcoRmro" to "RellyFi"
    } catch (_: Exception) {
        "MrcoRmro" to "RellyFi"
    }
}

val (ghOwner, ghRepo) = resolveGithubOwnerRepo()

android {
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    namespace = "com.sdm.music"
    compileSdk = 34

    defaultConfig {
        ndk {
        }
        applicationId = "com.sdm.music"
        minSdk = 24
        targetSdk = 34
        versionCode = 6
        versionName = "4.0.1"
        buildConfigField("String", "GITHUB_OWNER", "\"$ghOwner\"")
        buildConfigField("String", "GITHUB_REPO", "\"$ghRepo\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            val relPath = keystoreProps.getProperty("storeFile").orEmpty()
            val candidateFile = if (relPath.isNotBlank()) rootProject.file(relPath) else null
            if (candidateFile != null && candidateFile.exists()) {
                storeFile = candidateFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            } else {
                val dbg = signingConfigs.getByName("debug")
                storeFile = dbg.storeFile
                storePassword = dbg.storePassword
                keyAlias = dbg.keyAlias
                keyPassword = dbg.keyPassword
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // AndroidX Media3 (ExoPlayer + MediaSessionService + UI)
    val media3Version = "1.2.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")

    // ViewPager2 y DocumentFile para Storage Access Framework
    implementation("androidx.viewpager2:viewpager2:1.0.0")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // OkHttp para consultas API (LRCLIB lyrics)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

android.applicationVariants.configureEach {
    outputs.all {
        val outputImpl = this as com.android.build.gradle.internal.api.ApkVariantOutputImpl
        val abi = outputImpl.getFilter(com.android.build.VariantOutput.FilterType.ABI) ?: "universal"
        outputImpl.outputFileName = "RellyFi-${versionName}-${abi}.apk"
    }
}
