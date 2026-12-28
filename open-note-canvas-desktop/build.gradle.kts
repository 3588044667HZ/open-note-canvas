import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
}

group = "com.opennote.canvas"
version = "0.1.0"

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    implementation("com.opennote.canvas:open-note-canvas-core:0.1.0")

    implementation("org.apache.pdfbox:pdfbox:3.0.3")
    implementation("org.apache.poi:poi-ooxml:5.3.0")
    implementation("org.scilab.forge:jlatexmath:1.0.7")

    implementation("io.ktor:ktor-client-cio:3.0.0")
    implementation("io.ktor:ktor-client-content-negotiation:3.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

compose.desktop {
    application {
        mainClass = "MainKt"

        jvmArgs += listOf("-Xmx768m", "-Dfile.encoding=UTF-8")

        nativeDistributions {
            // SQLDelight/JDBC needs java.sql; PDFBox/POI/preview rendering need java.desktop/java.logging;
            // add modules missing from Compose's default jlink set.
            modules("java.sql", "java.naming", "java.desktop", "java.logging", "java.xml")
            targetFormats(TargetFormat.Exe, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "OpenNoteCanvas"
            packageVersion = "0.1.0"
            description = "Open Note Canvas Desktop"
            vendor = "OpenNote"
            copyright = "OpenNote"
            windows {
                menuGroup = "OpenNote"
                shortcut = true
                dirChooser = true
                upgradeUuid = "8f8a0d7e-5f0d-4a71-9a19-5e6f0e3c2b41"
            }
            linux {
                packageName = "opennote-canvas"
            }
        }
    }
}
