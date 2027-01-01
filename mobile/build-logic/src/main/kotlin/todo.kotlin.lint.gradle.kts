// Kotlin の書式（ktlint）と静的解析（detekt）。両方のビルドの全モジュールに付き、check と build で動く。
plugins {
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

// 書式の決まりは mobile/.editorconfig に書く
ktlint {
    version = catalog.findVersion("ktlint").get().requiredVersion
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(layout.settingsDirectory.file("../config/detekt/detekt.yml"))
    // 既定は src/main と src/test だけなので、commonMain なども見るように広げる
    source.setFrom("src")
}
