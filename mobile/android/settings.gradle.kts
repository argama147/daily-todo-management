pluginManagement {
    includeBuild("../build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "todo-android"

// "com.argama147.todo.shared:data" と書いた依存を、共通ビルドのモジュールに置き換える
includeBuild("../shared")

include(
    ":app",
    ":core:auth",
    ":core:designsystem",
    ":core:di",
    ":core:notification",
    ":core:testing",
    ":feature:history",
    ":feature:settings",
    ":feature:signin",
    ":feature:taskdetail",
    ":feature:tasks",
)
