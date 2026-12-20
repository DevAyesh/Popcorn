plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.1.10"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.10"
}

val privateOnboardingAssets = providers.gradleProperty("popcornPrivateAssets").orNull
if (privateOnboardingAssets != null) {
    check(System.getenv("CI").isNullOrBlank() && System.getenv("GITHUB_ACTIONS").isNullOrBlank()) {
        "The private onboarding artwork overlay must never be enabled in CI."
    }
}

android {
    namespace = "io.github.devayesh.popcorn"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.devayesh.popcorn"
        minSdk = 23
        targetSdk = 35
        versionCode = 13
        versionName = "3.1.1"
    }
    // Opt-in local preview only. The clean/default APK and every release remain clear of private art.
    privateOnboardingAssets?.let { path ->
        val overlay = file(path)
        require(overlay.isDirectory && overlay.resolve("artwork.json").isFile) {
            "popcornPrivateAssets must point to a validated local assets directory."
        }
        sourceSets.getByName("debug").assets.srcDir(overlay)
    }
    buildFeatures { compose = true }
    buildTypes {
        getByName("release") {
            // Keep the development/debug APK unchanged. Signing runs only in the protected distribution workflow.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Stable SDK-35 line: Material 3 1.3.x and Compose UI/Animation 1.8.x.
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    testImplementation("junit:junit:4.13.2")
}
