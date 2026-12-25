import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// The TV demo: Android TV and Fire TV, every TV placement on Google's sample ad tags (or an app's own settings, with its key).
android {
    namespace = "com.visionforgex.sampletv"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.visionforgex.sampletv"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        // Your TV app's key from its page on apps.visionforgex.com; the zeros play Google's sample ads.
        buildConfigField("String", "VFX_APP_KEY", "\"${(project.findProperty("vfxAppKey") as String?) ?: "vfx_000000000000000000000000"}\"")
        buildConfigField("String", "VFX_BASE_URL", "\"${(project.findProperty("vfxBaseUrl") as String?) ?: "https://apps.visionforgex.com"}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true   // Google's IMA SDK needs it in the app
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":vfx-tv"))
    coreLibraryDesugaring(libs.desugar)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
