plugins {
    id("todo.android.library")
}

dependencies {
    // AuthTokenProvider をここで実装する
    api("com.argama147.todo.shared:network")

    implementation(libs.play.services.auth)
}
