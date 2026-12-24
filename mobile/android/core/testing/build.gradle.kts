plugins {
    id("todo.android.library")
    id("todo.android.junit5")
}

dependencies {
    api("com.argama147.todo.shared:data")
    // MainDispatcherExtension の型を、使う側のテストにも見せる
    api(platform(libs.junit5.bom))
    api(libs.junit5.jupiter)
    api(libs.kotlinx.coroutines.test)
}
