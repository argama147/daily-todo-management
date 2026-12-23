plugins {
    id("todo.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    buildFeatures {
        compose = true
    }
}

dependencies {
    // app と feature は、このモジュールから Compose と Material 3 を受け取る
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
}
