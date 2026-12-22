import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core-pairing"))
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.websockets)
    testImplementation(project(":stick-core"))
    testImplementation(testFixtures(project(":stick-core")))
    testImplementation(project(":voice"))
    testImplementation(project(":social"))
    testImplementation(project(":automation"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
