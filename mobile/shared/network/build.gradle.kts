plugins {
    id("todo.kmp.library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            // エンジン（Android では OkHttp）は呼び出し側から渡す
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}
