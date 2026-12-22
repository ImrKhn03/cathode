plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.imrkhn03.cathode.pairing.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core-pairing"))
    implementation(libs.kotlinx.coroutines.android)
}
