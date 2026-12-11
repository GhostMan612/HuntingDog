import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val sourceCommit = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", "rev-parse", "HEAD")
}.standardOutput.asText.get().trim()
// T4-F9: a dirty tree used to record the clean HEAD. Mark it, so a build
// from uncommitted changes can never masquerade as a clean-HEAD build.
// Untracked files (??) do not count, matching `git describe --dirty`.
val sourceTreeDirty = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", "status", "--porcelain")
}.standardOutput.asText.get().lines().any { it.isNotBlank() && !it.startsWith("??") }
val sourceCommitField = if (sourceTreeDirty) "$sourceCommit-dirty" else sourceCommit

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val djiAppKey = (localProperties.getProperty("DJI_APP_KEY") ?: "")
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

android {
    namespace = "com.huntingdog"
    compileSdk = 37
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.huntingdog"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-alpha"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SOURCE_COMMIT", "\"$sourceCommitField\"")
        buildConfigField("String", "DJI_APP_KEY", "\"$djiAppKey\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            version = "3.22.1"
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("free") {
            dimension = "edition"
            buildConfigField("boolean", "IS_PRO_EDITION", "false")
            buildConfigField("int", "PRO_TRIAL_DAYS", "7")
            resValue("string", "app_name", "Hunting Dog")
        }
        create("pro") {
            dimension = "edition"
            applicationIdSuffix = ".pro"
            buildConfigField("boolean", "IS_PRO_EDITION", "true")
            buildConfigField("int", "PRO_TRIAL_DAYS", "0")
            resValue("string", "app_name", "Hunting Dog Pro")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Plan E (A-P3-31): keep full native debug symbols so native
            // crashes (SQLCipher/MapLibre/llama.cpp) are readable in Play
            // Console. The mapping-upload step is intentionally NOT added
            // here: it awaits Glenn's Play signing/AAB decision (A-P2-19),
            // because there is no signing story to upload a mapping under.
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    // P6 layer 2: AndroidX splash screen (branded icon on all API levels).
    implementation("androidx.core:core-splashscreen:1.0.1")
    // P6 layer 3: Lottie vector launch animation (Apache-2.0). 6.7.1 is the
    // latest verified on Maven Central (31 Oct 2025).
    implementation("com.airbnb.android:lottie-compose:6.7.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("net.zetetic:sqlcipher-android:4.21.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.zxing:core:3.5.3")
    add("freeImplementation", "com.android.billingclient:billing-ktx:7.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
