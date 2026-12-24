// Android のユニットテストを JUnit 5 で動かす設定。todo.android.library か application の後に書く。
plugins {
    id("de.mannodermaus.android-junit")
}

dependencies {
    "testImplementation"(platform(catalog.findLibrary("junit5-bom").get()))
    "testImplementation"(catalog.findLibrary("junit5-jupiter").get())
    "testImplementation"(catalog.findLibrary("kotlinx-coroutines-test").get())
    "testImplementation"(catalog.findLibrary("turbine").get())
    "testRuntimeOnly"(catalog.findLibrary("junit5-platform-launcher").get())
}
