plugins {
    id("todo.android.library")
    id("todo.android.junit5")
    alias(libs.plugins.ksp)
}

dependencies {
    implementation(project(":core:auth"))
    implementation("com.argama147.todo.shared:data")
    // BffApi を作るため。data は network を外に見せない
    implementation("com.argama147.todo.shared:network")

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.ktor.client.okhttp)
}

dependencies {
    // SampleBffApi の動きを確かめる
    testImplementation(project(":core:testing"))
}
