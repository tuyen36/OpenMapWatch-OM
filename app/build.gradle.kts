plugins {
    id("com.android.application")
}

android {
    namespace = "com.tuyen36.openmapwatch.om"
    compileSdk = providers.gradleProperty("propCompileSdkVersion").get().toInt()

    // AGP 9+ built-in Kotlin support.
    enableKotlin = true

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.tuyen36.openmapwatch.om"
        minSdk = providers.gradleProperty("propMinSdkVersion").get().toInt()
        targetSdk = providers.gradleProperty("propTargetSdkVersion").get().toInt()
        versionCode = 8
        versionName = "2.0-alpha8"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Required by the Organic Maps SDK (built with desugaring enabled).
        isCoreLibraryDesugaringEnabled = true
    }

    // The native core reads .mwm maps, fonts and packed polygons directly from the APK
    // using random access, so they must be stored uncompressed.
    androidResources {
        noCompress += listOf("png", "mwm", "ttf", "packed_polygons.bin")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    val sdkVersion = providers.gradleProperty("sdkVersion").getOrElse("0.0.0-sdk-check")

    // Organic Maps SDK: renderer, offline maps framework, location, search, routing.
    implementation("app.organicmaps.sdk:sdk:$sdkVersion")
    // Bundled World + WorldCoasts overview maps; detailed regions are downloaded in-app.
    implementation("app.organicmaps.sdk:maps-world:$sdkVersion")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.13.0")
}
