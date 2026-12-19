plugins {
    id("com.android.application") version "8.9.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

val clockVersion = providers.fileContents(rootProject.layout.projectDirectory.file("VERSION"))
    .asText.get().trimEnd('\n')
val versionParts = clockVersion.split(".")
require(Regex("""(0|[1-9][0-9]{0,2})(\.(0|[1-9][0-9]{0,2})){2}""").matches(clockVersion)) {
    "VERSION must use MAJOR.MINOR.PATCH with parts from 0 to 999"
}
val clockVersionCode = versionParts.fold(0) { code, part -> code * 1_000 + part.toInt() }
require(clockVersionCode > 0) { "VERSION must be greater than 0.0.0" }

android {
    namespace = "com.pixelkarma.pkclock"
    compileSdk = 35
    defaultConfig {
        minSdk = 29
        targetSdk = 35
        versionCode = clockVersionCode
        versionName = clockVersion
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.compose.material:material-icons-core:1.6.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
