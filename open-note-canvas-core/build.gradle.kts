import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform") version "2.2.10"
    kotlin("plugin.serialization") version "2.2.10"
    id("com.android.library") version "8.10.1"
    id("app.cash.sqldelight") version "2.1.0"
}

group = "com.opennote.canvas"
version = "0.1.0"

kotlin {
    jvmToolchain(17)

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("io.ktor:ktor-client-core:3.0.0")
            api("app.cash.sqldelight:runtime:2.1.0")
        }
        jvmMain.dependencies {
            implementation("io.ktor:ktor-client-cio:3.0.0")
            implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
            implementation("org.xerial:sqlite-jdbc:3.46.1.3")
        }
        androidMain.dependencies {
            implementation("io.ktor:ktor-client-okhttp:3.0.0")
            implementation("app.cash.sqldelight:android-driver:2.1.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
            implementation("io.ktor:ktor-client-mock:3.0.0")
        }
        val jvmTest by getting {
            dependencies {
                implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
                implementation("org.xerial:sqlite-jdbc:3.46.1.3")
            }
        }
    }
}

android {
    namespace = "com.opennote.canvas.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

sqldelight {
    databases {
        create("CanvasDatabase") {
            packageName.set("com.opennote.canvas.core.db")
            srcDirs.setFrom("src/commonMain/sqldelight")
        }
    }
}
