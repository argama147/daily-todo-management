plugins {
    id("todo.kmp.library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            implementation(project(":network"))
            api(libs.kotlinx.coroutines.core)
            implementation(libs.androidx.datastore.preferences.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.turbine)
        }
    }
}
