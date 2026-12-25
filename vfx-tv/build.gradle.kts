import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    `maven-publish`
}

android {
    namespace = "com.visionforgex.ads.tv"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Google's IMA SDK (and Media3's IMA extension) need core library desugaring, in this module's tests and in every app
        isCoreLibraryDesugaringEnabled = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { t -> System.getenv("VFX_MAVEN_MIRROR")?.let { t.systemProperty("robolectric.dependency.repo.url", it) } }
        }
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
    }
}

dependencies {
    api(project(":vfx-core"))
    // Google's IMA SDK comes with Media3's IMA extension (the pair Media3 tests together)
    api(libs.media3.exoplayer)
    api(libs.media3.ui)
    api(libs.media3.ima)
    // reads a video's length before it plays, when the app does not give it (the breaks are planned with it)
    implementation(libs.media3.inspector)
    coreLibraryDesugaring(libs.desugar)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "vfx-tv"
                pom {
                    name.set("VisionForgeX SDK for TV")
                    description.set("The VisionForgeX SDK for Android TV and Fire TV: video ad breaks through Google's IMA SDK and Media3.")
                    url.set("https://github.com/VisionForgeX/visionforgex-android-sdk")
                    licenses { license { name.set("Apache-2.0"); url.set("https://www.apache.org/licenses/LICENSE-2.0") } }
                }
            }
        }
    }
}
