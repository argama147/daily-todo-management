// mobile/android の feature に共通の設定。feature 同士は依存させない。
plugins {
    id("todo.android.library")
    id("todo.android.junit5")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation("com.argama147.todo.shared:data")

    implementation(catalog.findLibrary("androidx-hilt-viewmodel-compose").get())
    implementation(catalog.findLibrary("androidx-lifecycle-runtime-compose").get())
    implementation(catalog.findLibrary("androidx-navigation3-runtime").get())
    implementation(catalog.findLibrary("hilt-android").get())
    ksp(catalog.findLibrary("hilt-compiler").get())

    testImplementation(project(":core:testing"))
}
