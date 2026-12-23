plugins {
    id("todo.android.library")
}

dependencies {
    // フェイクの Repository と、テスト用の Dispatcher を置く（I4）
    api("com.argama147.todo.shared:data")
}
