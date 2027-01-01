plugins {
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    implementation(libs.gradlePlugin.android)
    implementation(libs.gradlePlugin.detekt)
    implementation(libs.gradlePlugin.hilt)
    implementation(libs.gradlePlugin.junit5)
    implementation(libs.gradlePlugin.kotlin)
    implementation(libs.gradlePlugin.kotlin.compose)
    implementation(libs.gradlePlugin.kotlin.serialization)
    implementation(libs.gradlePlugin.ksp)
    implementation(libs.gradlePlugin.ktlint)
    implementation(libs.gradlePlugin.roborazzi)
}
