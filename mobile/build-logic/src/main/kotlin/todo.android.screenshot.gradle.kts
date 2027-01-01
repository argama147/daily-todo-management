// 画面のスクリーンショットテスト（Roborazzi）。todo.android.library か application の後に書く。
// 実機やエミュレーターは使わず、JVM の上で Robolectric が描く。
import com.android.build.api.dsl.CommonExtension

plugins {
    id("todo.android.junit5")
    id("io.github.takahirom.roborazzi")
}

extensions.configure<CommonExtension> {
    testOptions.unitTests.isIncludeAndroidResources = true
    // robolectric.properties を全モジュールで共用する
    sourceSets.getByName("test").resources.directories +=
        layout.settingsDirectory.dir("../config/robolectric").asFile.path
}

roborazzi {
    // 基準画像。リポジトリに入れる
    outputDir = layout.projectDirectory.dir("src/test/screenshots")
}

dependencies {
    // Robolectric が JUnit 5 に対応していないので、JUnit 4 のテストを JUnit 5 の仕組みの上で動かす
    "testImplementation"(catalog.findLibrary("junit4").get())
    "testRuntimeOnly"(catalog.findLibrary("junit5-vintage-engine").get())

    "testImplementation"(catalog.findLibrary("androidx-activity-compose").get())
    "testImplementation"(catalog.findLibrary("androidx-test-core").get())
    "testImplementation"(catalog.findLibrary("robolectric").get())
    "testImplementation"(catalog.findLibrary("roborazzi").get())
    "testImplementation"(catalog.findLibrary("roborazzi-compose").get())
}

// build でも基準画像と比べる
tasks.named("check") {
    dependsOn("verifyRoborazziDebug")
}
