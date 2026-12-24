// mobile/android の app の設定。Compose と Hilt を使う。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("todo.kotlin.lint")
}

configureAndroid(android)

android {
    defaultConfig {
        targetSdk = catalogInt("android-targetSdk")
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(catalog.findLibrary("hilt-android").get())
    ksp(catalog.findLibrary("hilt-compiler").get())
}
