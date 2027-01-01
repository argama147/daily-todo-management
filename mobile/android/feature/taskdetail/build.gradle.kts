plugins {
    id("todo.android.feature")
    id("todo.android.screenshot")
}

dependencies {
    // システムの「戻る」を受けて、書きかけの文字を一覧へ持ち帰る
    implementation(libs.androidx.activity.compose)

    // 欄を離れると保存する動きを、Robolectric の上で確かめる
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
