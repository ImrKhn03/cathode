plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.imrkhn03.cathode.stick"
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
    implementation(project(":core-media"))
    api(project(":core-pairing-android"))
    api(project(":stick-core"))
    api(project(":adapters"))
    api(project(":library"))
    api(project(":automation"))
    api(project(":smarthome"))
    api(project(":social"))
    api(project(":voice"))
    api(project(":web"))
    api(project(":putio"))
    api(project(":vision"))
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.mediapipe.tasks.vision) {
        exclude(group = "com.google.ai.edge.litertlm", module = "litertlm-android")
    }
    constraints {
        implementation(libs.guava) { because("MediaPipe asks for Guava 27, which has known security flaws") }
        implementation(libs.protobuf.javalite) { because("MediaPipe asks for protobuf 4.26.1, open to CVE-2024-7254") }
    }
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
