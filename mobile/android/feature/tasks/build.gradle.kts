plugins {
    id("todo.android.feature")
    id("todo.android.screenshot")
}

dependencies {
    // 長押しの並べ替えのように、指の動きで決まるものを Robolectric の上で確かめる
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
