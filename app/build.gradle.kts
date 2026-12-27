import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.genzo.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.genzo.vpn"
        minSdk = 24
        targetSdk = 35
        versionCode = providers.gradleProperty("versionCode").map { it.toInt() }.orElse(1).get()
        versionName = providers.gradleProperty("versionLabel").orElse("v1").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "CORE_VERSION", "\"1.14.11\"")
    }

    val fileSigningProperties = Properties().apply {
        rootProject.file("signing/genzo-release.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
    val releaseKeystore = listOf(
        rootProject.file("signing/genzo-release.p12"),
        file("release.keystore"),
    ).firstOrNull { it.isFile } ?: rootProject.file("signing/genzo-release.p12")
    val releaseStorePassword = providers.gradleProperty("releaseStorePassword")
        .orElse(fileSigningProperties.getProperty("storePassword") ?: "")
    val releaseKeyAlias = providers.gradleProperty("releaseKeyAlias")
        .orElse(fileSigningProperties.getProperty("keyAlias") ?: "")
    val releaseKeyPassword = providers.gradleProperty("releaseKeyPassword")
        .orElse(fileSigningProperties.getProperty("keyPassword") ?: "")
    val hasReleaseSigning = releaseKeystore.isFile &&
        releaseStorePassword.get().isNotBlank() &&
        releaseKeyAlias.get().isNotBlank() &&
        releaseKeyPassword.get().isNotBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // fetched and SHA-256 verified by scripts/fetch-libbox.sh before CI builds
    implementation(files("libs/libbox.aar"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
