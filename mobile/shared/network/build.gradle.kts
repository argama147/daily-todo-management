plugins {
    id("todo.kmp.library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            // エンジン（Android では OkHttp）は呼び出し側から渡す
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.auth)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

// テストが読むモジュールの外のファイル。書かないと、例だけを変えたときに前の結果が使われる
tasks.named("jvmTest") {
    inputs.dir(layout.settingsDirectory.dir("../../api/fixtures"))
        .withPropertyName("contractFixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
