import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// ATV for Windows. The screens and data code are the Fire Stick app's own files (../android),
// compiled for the desktop with Compose for Desktop; only the platform parts live here
// (video through libmpv, settings storage, encrypted logins, updater, window).

plugins {
    kotlin("jvm") version "2.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
}

val vCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
val vName = (findProperty("versionName") as String?) ?: "0.2.$vCode"
val updateRepo = ((findProperty("updateRepo") as String?) ?: "").ifBlank { "adamjokic9/glint" }

/** -PlocalStubs=true: compile without Google's Maven repository (compile check only, can't run). */
val localStubs = findProperty("localStubs") == "true"
val shared = rootDir.resolve("../android/app/src/main/java")
val genDir = layout.buildDirectory.dir("generated/buildconfig")

val buildConfig by tasks.registering {
    inputs.property("v", "$vCode|$vName|$updateRepo")
    outputs.dir(genDir)
    doLast {
        val f = genDir.get().file("BuildConfig.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            """
            package app.adamtv.tv

            object BuildConfig {
                const val VERSION_CODE = $vCode
                const val VERSION_NAME = "$vName"
                const val UPDATE_REPO = "$updateRepo"
            }
            """.trimIndent()
        )
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    sourceSets.main {
        kotlin.srcDir(shared)
        kotlin.srcDir(buildConfig)
        if (localStubs) kotlin.srcDir("localstubs")
        // Android-only files; their Windows versions are in src/main/kotlin/desktop.
        kotlin.exclude(
            "app/adamtv/tv/AdamTVApp.kt",
            "app/adamtv/tv/MainActivity.kt",
            "app/adamtv/tv/EasterEgg.kt",
            "app/adamtv/tv/Updater.kt",
            "app/adamtv/tv/data/Crypto.kt",
            "app/adamtv/tv/player/**",
            "app/adamtv/tv/ui/PlayerSurface.kt",
        )
    }
}

sourceSets.main {
    resources.srcDir("src/main/resources")
    // The easter egg's picture and sound, shared with the Fire Stick app.
    resources.srcDir(layout.buildDirectory.dir("egg"))
}

val eggFiles by tasks.registering(Copy::class) {
    from(rootDir.resolve("../android/app/src/main/res/drawable-nodpi/egg.jpg"))
    from(rootDir.resolve("../android/app/src/main/res/raw/egg.m4a"))
    into(layout.buildDirectory.dir("egg/egg"))
}
tasks.named("processResources") { dependsOn(eggFiles) }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.foundation)
    implementation(compose.materialIconsExtended)
    if (!localStubs) implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("com.google.code.gson:gson:2.11.0")   // android.util.JsonReader stand-in
    implementation("org.json:json:20240303")              // org.json, built into Android
    implementation("net.java.dev.jna:jna-platform:5.15.0") // libmpv + Windows DPAPI
}

compose.desktop {
    application {
        mainClass = "app.adamtv.tv.MainKt"
        jvmArgs += listOf("-XX:+UseSerialGC", "-Xms64m", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "ATV"
            // MSI versions need MAJOR > 0; the app itself reports vName (0.2.N).
            packageVersion = "1.2.$vCode"
            description = "ATV IPTV player"
            vendor = "ATV"
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            modules("java.net.http", "jdk.crypto.ec", "java.naming", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icon.ico"))
                menu = true
                menuGroup = "ATV"
                shortcut = true
                perUserInstall = true
                dirChooser = false
                // Never change: lets a new MSI replace the installed version.
                upgradeUuid = "6b0f3c55-8a7e-4c4e-9d2a-1f6c2a7e5b31"
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}
