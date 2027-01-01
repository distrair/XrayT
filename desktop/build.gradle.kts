plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    application
}
repositories {
    mavenCentral()
    // A missing artifact allows fallback. A blocked host or a timeout can
    // stop Gradle before it tries another repository, so allow skipping Google.
    if (!providers.gradleProperty("androidxMirrorOnly").isPresent) google()
    maven("https://maven.aliyun.com/repository/google") {
        content { includeGroupByRegex("androidx\\..*") }
    }
}
kotlin {
    jvmToolchain(17)
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("*.kt", "app/xrayt/Updates.kt", "app/xrayt/UpdateTransfer.kt", "app/xrayt/Data.kt", "app/xrayt/ConfigBuilder.kt", "app/xrayt/ConnectionControls.kt",
            "app/xrayt/AppRoutingPane.kt", "app/xrayt/SettingsPane.kt", "app/xrayt/ConnectionPane.kt", "app/xrayt/SubsTab.kt", "app/xrayt/Fetcher.kt", "app/xrayt/XrayPinger.kt", "app/xrayt/QrCode.kt")
    }
}
val arch = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x64"
val composeVersion = "1.13.0"
// Keep the full extended icon catalog (36 MiB) out of the Linux distribution.
// Compile against the same subset we ship so missing icons fail at build time.
val extendedIcons by configurations.creating { isTransitive = false }
val desktopIcons by tasks.registering(Jar::class) {
    val icons = listOf("Apps", "PowerSettingsNew", "DeleteOutline", "FolderOpen", "Link", "MonitorHeart", "Subscriptions")
    val outlined = listOf("Apps", "PowerSettingsNew", "Subscriptions")
    inputs.property("icons", icons)
    inputs.property("outlined", outlined)
    archiveClassifier.set("desktop-icons")
    from(provider { zipTree(extendedIcons.singleFile) }) {
        include("META-INF/**")
        for (icon in icons) {
            include("androidx/compose/material/icons/filled/${icon}Kt*.class")
        }
        for (icon in outlined) {
            include("androidx/compose/material/icons/outlined/${icon}Kt*.class")
        }
    }
}
dependencies {
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-$arch:$composeVersion")
    implementation("androidx.navigationevent:navigationevent-compose:1.1.1")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    extendedIcons("org.jetbrains.compose.material:material-icons-extended-desktop:1.7.3")
    implementation(files(desktopIcons))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
}
tasks.jar {
    manifest.attributes["Implementation-Version"] = providers.gradleProperty("appVersionName").orElse(providers.environmentVariable("APP_VERSION_NAME")).orElse("Development").get()
}
application { mainClass = "app.xrayt.MainKt" }
tasks.withType<JavaExec> { systemProperty("jna.library.path", file("build/native")) }
tasks.test { systemProperty("jna.library.path", file("build/native")) }
// Use Android's complete launcher image for the window and the Linux desktop entry.
val launcherIcon = file("../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png")
tasks.processResources { from(launcherIcon) }
distributions.main {
    contents {
        from(launcherIcon)
        from("build/native/libXray.so") { into("lib") }
    }
}

// The JetBrains forwarding jars have the same names as the AndroidX runtime
// jars they depend on. Resolve directly to the implementations for installDist.
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        for (artifact in listOf("runtime", "runtime-saveable")) {
            substitute(module("org.jetbrains.compose.runtime:$artifact"))
                .using(module("androidx.compose.runtime:$artifact:$composeVersion"))
        }
    }
}
