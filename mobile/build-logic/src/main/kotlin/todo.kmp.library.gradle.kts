// mobile/shared の model・network・data に共通の設定。
// ターゲットは Android と jvm の2つ。jvm はテストを速く回すためのもので、アプリには使わない。
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
    id("todo.kotlin.lint")
}

val libs = the<VersionCatalogsExtension>().named("libs")

fun version(alias: String): Int = libs.findVersion(alias).get().requiredVersion.toInt()

// android ビルドは "com.argama147.todo.shared:data" のように書いて、このビルドのモジュールを取り込む
group = "com.argama147.todo.shared"

kotlin {
    jvmToolchain(version("jdk"))

    jvm()

    android {
        namespace = "com.argama147.todo.shared.${project.name}"
        compileSdk = version("android-compileSdk")
        minSdk = version("android-minSdk")
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
