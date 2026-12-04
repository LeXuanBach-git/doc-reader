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
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Bản release dùng tạm khoá debug để cài được ngay; khi đưa lên CH Play hãy tạo khoá riêng.
            signingConfig = signingConfigs.getByName("debug")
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
    implementation("androidx.webkit:webkit:1.12.1")
}

/*
 * Tải thư viện đọc PDF (pdf.js) và Word (mammoth.js) vào app lúc build,
 * để app đọc được hoàn toàn khi không có mạng.
 */
val webLibs = mapOf(
    "pdf.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.min.js",
    "pdf.worker.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.worker.min.js",
    "mammoth.browser.min.js" to "https://cdnjs.cloudflare.com/ajax/libs/mammoth/1.6.0/mammoth.browser.min.js",
)
val libDir = layout.projectDirectory.dir("src/main/assets/lib")

val fetchWebLibs by tasks.registering {
    description = "Download pdf.js and mammoth.js into assets"
    outputs.dir(libDir)
    doLast {
        val dir = libDir.asFile
        dir.mkdirs()
        webLibs.forEach { (name, url) ->
            val f = File(dir, name)
            if (!f.exists() || f.length() == 0L) {
                println("Downloading $name")
                URL(url).openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchWebLibs) }
