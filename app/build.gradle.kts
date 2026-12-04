import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.docreader"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.docreader"
        minSdk = 26
        targetSdk = 35
        // Mỗi lần GitHub build, số phiên bản tự tăng để cài đè được lên bản cũ
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.$run"
    }

    // Khoá ký cố định lấy từ GitHub Secrets (KEYSTORE_BASE64, KEYSTORE_PASSWORD),
    // để mọi bản build cùng chữ ký và cài đè được. Không bao giờ để khoá trong kho chứa.
    val keystore = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    if (keystore != null) {
        signingConfigs.create("app") {
            storeFile = keystore
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "docreader"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystore != null) signingConfigs.getByName("app") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.12.1")
}

/*
 * Tải thư viện đọc PDF (pdf.js), Word (mammoth.js) và Excel (SheetJS) vào app lúc build,
 * để app đọc được hoàn toàn khi không có mạng.
 */
val webLibs = mapOf(
    "lib/pdf.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.min.js",
    "lib/pdf.worker.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.worker.min.js",
    "lib/mammoth.browser.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/mammoth/1.6.0/mammoth.browser.min.js",
    "xlsx.full.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/xlsx/0.18.5/xlsx.full.min.js",
    "pdf-lib.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/pdf-lib/1.17.1/pdf-lib.min.js",
)
val assetDir = layout.projectDirectory.dir("src/main/assets")

val fetchWebLibs by tasks.registering {
    description = "Download pdf.js, mammoth.js and SheetJS into assets"
    outputs.files(webLibs.keys.map { assetDir.file(it) })
    doLast {
        webLibs.forEach { (name, url) ->
            val f = File(assetDir.asFile, name)
            f.parentFile.mkdirs()
            if (!f.exists() || f.length() == 0L) {
                println("Downloading $name")
                URL(url).openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchWebLibs) }
