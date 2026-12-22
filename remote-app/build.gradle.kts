plugins {
    alias(libs.plugins.android.application)
}

val releaseKeystore = providers.environmentVariable("CATHODE_KEYSTORE")
val releasePassword = providers.environmentVariable("CATHODE_KEYSTORE_PASSWORD")

android {
    namespace = "io.github.imrkhn03.cathode.remoteapp"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.imrkhn03.cathode.remote"
        minSdk = 26
        targetSdk = 36
        versionCode = libs.versions.app.versionCode.get().toInt()
        versionName = libs.versions.app.version.get()
    }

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

    packaging {
        resources {
            excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

dependencies {
    implementation(project(":remote-ui"))
    implementation(project(":core-design"))
}
