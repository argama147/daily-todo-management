plugins {
    id("todo.android.application")
    id("todo.android.junit5")
}

android {
    namespace = "com.argama147.todaytodo"

    defaultConfig {
        // Google Play で公開した後は変えられない（R2）
        applicationId = "com.argama147.todaytodo"
        versionCode = 1
        versionName = "0.1.0"
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:di"))
    implementation(project(":core:notification"))
    implementation(project(":feature:history"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:signin"))
    implementation(project(":feature:taskdetail"))
    implementation(project(":feature:tasks"))
    // 一覧と詳細の間で、TaskId と TaskEdit を受け渡す
    implementation("com.argama147.todo.shared:data")

    implementation(libs.androidx.activity.compose)
    // 画面の切り替えは app がまとめる
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.ui)

    // 詳細を閉じたときの、一覧への渡す順を確かめる
    testImplementation(project(":core:testing"))
}
