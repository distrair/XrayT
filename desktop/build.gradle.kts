plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    application
}
repositories { mavenCentral(); google() }
kotlin {
    jvmToolchain(17)
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("*.kt", "app/xrayt/Data.kt", "app/xrayt/ConfigBuilder.kt",
            "app/xrayt/Fetcher.kt", "app/xrayt/XrayPinger.kt", "app/xrayt/QrCode.kt")
    }
}
val arch = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x64"
dependencies {
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-$arch:1.9.3")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
}
application { mainClass = "app.xrayt.MainKt" }
tasks.withType<JavaExec> { systemProperty("jna.library.path", file("build/native")) }
tasks.test { systemProperty("jna.library.path", file("build/native")) }
distributions.main { contents { from("build/native/libXray.so") { into("lib") } } }
