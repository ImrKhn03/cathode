plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val releaseKeystore = providers.environmentVariable("CATHODE_KEYSTORE")
val releasePassword = providers.environmentVariable("CATHODE_KEYSTORE_PASSWORD")

android {
    namespace = "io.github.imrkhn03.cathode"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.imrkhn03.cathode"
        minSdk = 26
        targetSdk = 36
        versionCode = libs.versions.app.versionCode.get().toInt()
        versionName = libs.versions.app.version.get()
        // Phones are ARM. Leaving out the x86 copies of the vision libraries halves the download.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // The release key stays outside the repository; scripts/release.sh passes it in.
    signingConfigs {
        create("release") {
            storeFile = releaseKeystore.orNull?.let(::file)
            storePassword = releasePassword.orNull
            keyAlias = "cathode"
            keyPassword = releasePassword.orNull
        }
    }

    buildTypes {
        release {
            signingConfig = if (releaseKeystore.isPresent) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

dependencies {
    implementation(project(":stick-services"))
    implementation(project(":tv-launcher"))
    implementation(project(":remote-ui"))
    implementation(project(":core-design"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.junit)
}
