import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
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
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    testFixturesApi(project(":core-pairing"))
    testImplementation(project(":remote-client"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
