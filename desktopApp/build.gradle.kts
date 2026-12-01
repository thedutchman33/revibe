import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val revibeVersion = providers.gradleProperty("revibeVersion").get()

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
    }

    sourceSets {
        val desktopMain by getting {
            dependencies {
                implementation(project(":shared"))
                implementation(libs.jna.platform)
                implementation(compose.desktop.currentOs)
                implementation(compose.material3)
                implementation(compose.materialIconsExtended)
            }
        }
    }
}

// The Spotify sign-in helper is a WebView2 WinForms executable, ported from
// Metrolist. Build it with the .NET SDK and place it in the Compose app
// resources directory so packaged builds can launch it.
val windowsHost = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val macHost = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
val wv2HelperPublishDir = layout.buildDirectory.dir("wv2-helper/publish")
val spotifyHelperResourcesDir = layout.projectDirectory.dir("spotifyHelperResources")

val publishSpotifyLoginHelper by tasks.registering(Exec::class) {
    onlyIf { windowsHost }
    workingDir = projectDir
    commandLine(
        "dotnet",
        "publish",
        "wv2-helper/RevibeWv2Helper.csproj",
        "-c",
        "Release",
        "-r",
        "win-x64",
        "--self-contained",
        "true",
        "-p:PublishSingleFile=true",
        "-p:IncludeNativeLibrariesForSelfExtract=true",
        "-p:DebugType=None",
        "-p:DebugSymbols=false",
        "-o",
        wv2HelperPublishDir.get().asFile.absolutePath,
    )
    inputs.files("wv2-helper/Program.cs", "wv2-helper/RevibeWv2Helper.csproj")
    outputs.dir(wv2HelperPublishDir)
}

val prepareSpotifyLoginHelper by tasks.registering(Copy::class) {
    onlyIf { windowsHost }
    dependsOn(publishSpotifyLoginHelper)
    // The root copy is used by `gradlew run`; Compose only packages the
    // common/windows/win subdirectories, so the windows copy is the one that
    // ships in a distributable.
    from(wv2HelperPublishDir.map { it.file("revibe-wv2-helper.exe") })
    from(wv2HelperPublishDir.map { it.file("revibe-wv2-helper.exe") }) { into("windows") }
    into(spotifyHelperResourcesDir)
}

if (windowsHost) {
    tasks.matching {
        it.name == "run" ||
            it.name == "createDistributable" ||
            it.name == "prepareAppResources" ||
            it.name.startsWith("package")
    }.configureEach {
        dependsOn(prepareSpotifyLoginHelper)
    }
}

compose.desktop {
    application {
        mainClass = "com.revibe.desktop.MainKt"

        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Drevibe.version=$revibeVersion")

        nativeDistributions {
            if (macHost) {
                targetFormats(TargetFormat.Dmg)
            } else {
                targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            }
            packageName = "Revibe"
            packageVersion = revibeVersion
            description = "ReVibe - Your music. Your vibe."
            vendor = "Revibe"
            copyright = "Copyright 2026 Revibe"
            appResourcesRootDir.set(spotifyHelperResourcesDir)
            // java.net.http is used by the update downloader; without it every
            // packaged build crashes before the first byte is transferred.
            modules("java.sql", "java.naming", "java.net.http", "jdk.httpserver", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icons/revibe.ico"))
                menuGroup = "ReVibe"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "96abee54-a741-4118-b1cd-23080db60d33"
            }
            macOS {
                iconFile.set(project.file("icons/revibe.icns"))
                bundleID = "com.revibe.desktop"
                dockName = "Revibe"
            }
        }
    }
}
