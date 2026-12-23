plugins {
    id("todo.kmp.library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
        }
    }
}

// テストが読むモジュールの外のファイル。書かないと、例だけを変えたときに前の結果が使われる
tasks.named("jvmTest") {
    inputs.dir(layout.settingsDirectory.dir("../../api/fixtures/categorize"))
        .withPropertyName("categorizeFixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
