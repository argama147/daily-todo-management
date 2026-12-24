import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** convention plugin の中では libs.… の形で書けないので、名前で引く */
internal val Project.catalog: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.catalogInt(alias: String): Int =
    catalog.findVersion(alias).get().requiredVersion.toInt()

/** app と core・feature に共通の設定（SDK と Java の版） */
internal fun Project.configureAndroid(android: CommonExtension) {
    val jdk = catalogInt("jdk")
    android.compileSdk {
        version = release(catalogInt("android-compileSdk")) {
            minorApiLevel = catalogInt("android-compileSdkMinor")
        }
    }
    android.defaultConfig.minSdk = catalogInt("android-minSdk")
    android.compileOptions.sourceCompatibility = JavaVersion.toVersion(jdk)
    android.compileOptions.targetCompatibility = JavaVersion.toVersion(jdk)
    extensions.configure<KotlinAndroidProjectExtension> { jvmToolchain(jdk) }
}
