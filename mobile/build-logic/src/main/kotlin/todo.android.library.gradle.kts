// mobile/android の core・feature に共通の設定。
plugins {
    id("com.android.library")
    id("todo.kotlin.lint")
}

configureAndroid(android)

android {
    // :core:auth は com.argama147.todaytodo.core.auth になる
    namespace = "com.argama147.todaytodo" + path.replace(':', '.')
}
