@file:Suppress("DEPRECATION")

val revibeVersion = providers.gradleProperty("revibeVersion").get()

// Firebase's public Android config. These values are not secrets, but they are
// supplied per build so a checkout without a Firebase project still compiles and
// runs; push registration is simply disabled until they are present.
fun firebaseValue(environment: String, property: String): String =
    providers.environmentVariable(environment)
        .orElse(providers.gradleProperty(property))
        .orElse("")
        .get()
        .trim()

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val firebaseReleaseApplicationId = firebaseValue("REVIBE_FIREBASE_RELEASE_APP_ID", "revibeFirebaseReleaseAppId")
val firebaseDebugApplicationId = firebaseValue("REVIBE_FIREBASE_DEBUG_APP_ID", "revibeFirebaseDebugAppId")
val firebaseApiKey = firebaseValue("REVIBE_FIREBASE_API_KEY", "revibeFirebaseApiKey")
val firebaseProjectId = firebaseValue("REVIBE_FIREBASE_PROJECT_ID", "revibeFirebaseProjectId")
val firebaseSenderId = firebaseValue("REVIBE_FIREBASE_SENDER_ID", "revibeFirebaseSenderId")

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.revibe.android"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.revibe.android"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        // Monotonic code derived from the semantic version so an APK update is accepted.
        versionCode = revibeVersion.split('.').let { parts ->
            (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 10_000 +
                (parts.getOrNull(1)?.toIntOrNull() ?: 0) * 100 +
                (parts.getOrNull(2)?.toIntOrNull() ?: 0)
        }
        versionName = revibeVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "FIREBASE_API_KEY", buildConfigString(firebaseApiKey))
        buildConfigField("String", "FIREBASE_PROJECT_ID", buildConfigString(firebaseProjectId))
        buildConfigField("String", "FIREBASE_SENDER_ID", buildConfigString(firebaseSenderId))
        // The same public resources the google-services plugin would generate.
        // FirebaseInitProvider uses them when google_app_id exists; without the
        // project id, Firebase Installations (and therefore Crashlytics uploads)
        // fails even though manual FirebaseApp options are complete.
        resValue("string", "gcm_defaultSenderId", firebaseSenderId)
        resValue("string", "google_api_key", firebaseApiKey)
        resValue("string", "project_id", firebaseProjectId)
    }

  buildTypes {
    debug {
        applicationIdSuffix = ".debug"
        versionNameSuffix = "-debug"
        buildConfigField("String", "FIREBASE_APP_ID", buildConfigString(firebaseDebugApplicationId))
        // Crashlytics refuses to initialize without this resource. The Gradle
        // plugin that normally writes it also requires google-services.json,
        // which Revibe deliberately does not check in; write it per variant
        // instead. Release builds are not minified, so no mapping upload is
        // needed; use the Firebase CLI if that changes.
        resValue("string", "com.crashlytics.android.build_id", "revibe-debug-$revibeVersion")
        // Firebase Analytics reads this resource directly; manual FirebaseApp
        // init alone leaves it disabled with "Missing google_app_id".
        resValue("string", "google_app_id", firebaseDebugApplicationId)
    }
    release {
        isMinifyEnabled = false
        buildConfigField("String", "FIREBASE_APP_ID", buildConfigString(firebaseReleaseApplicationId))
        resValue("string", "com.crashlytics.android.build_id", "revibe-release-$revibeVersion")
        resValue("string", "google_app_id", firebaseReleaseApplicationId)
        // Signing is intentionally unset: a release AAB/APK is produced with
        // the debug keystore for local testing until a Play signing key exists.
        signingConfig = signingConfigs.getByName("debug")
    }
}

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // AGP 9 disables variant resValues unless requested; Crashlytics needs
        // com.crashlytics.android.build_id in each build type.
        resValues = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/INDEX.LIST",
            "META-INF/DEPENDENCIES",
        )
    }
}

// A release APK without these public values silently skips Firebase setup, so
// it can never obtain an FCM token and Admin Mode shows no eligible accounts.
// Fail the package step instead of shipping another notification-dead build.
val missingReleaseFirebase = buildList {
    if (firebaseReleaseApplicationId.isBlank()) add("REVIBE_FIREBASE_RELEASE_APP_ID")
    if (firebaseApiKey.isBlank()) add("REVIBE_FIREBASE_API_KEY")
    if (firebaseProjectId.isBlank()) add("REVIBE_FIREBASE_PROJECT_ID")
    if (firebaseSenderId.isBlank()) add("REVIBE_FIREBASE_SENDER_ID")
}
val checkReleaseFirebaseConfig = tasks.register("checkReleaseFirebaseConfig") {
    group = "verification"
    description = "Fails when a release build is missing its public Firebase configuration."
    doLast {
        if (missingReleaseFirebase.isNotEmpty()) {
            error(
                "Release builds need Firebase configuration. Missing: " +
                    missingReleaseFirebase.joinToString(", ") +
                    ". Set the REVIBE_FIREBASE_* environment variables or the matching " +
                    "gradle.properties values; without them the app cannot register for push."
            )
        }
    }
}
tasks.matching { it.name == "packageRelease" || it.name == "packageReleaseBundle" }.configureEach {
    dependsOn(checkReleaseFirebaseConfig)
}


dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)

    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.animation)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.ui)
    implementation(compose.components.resources)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.media3.datasource)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.1")
}
