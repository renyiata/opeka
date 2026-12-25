import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

// The release workflow passes the tag without "v", for example -PreleaseVersion=0.1.0 (SYS-9).
val releaseVersion = providers.gradleProperty("releaseVersion").orNull

/** major x 10000 + minor x 100 + patch. Minor and patch stop at 99, so a later version always has a higher code. */
fun versionCodeOf(version: String): Int {
    val parts = Regex("""(0|[1-9]\d{0,3})\.(0|[1-9]\d?)\.(0|[1-9]\d?)""").matchEntire(version)?.destructured
    requireNotNull(parts) { "The version must look like 1.2.3, with minor and patch at most 99: $version" }
    val (major, minor, patch) = parts
    return (major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt())
        .also { require(it > 0) { "The version must be above 0.0.0" } }
}

android {
    namespace = "app.opeka.mobile"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.opeka"
        minSdk = 35
        // Android 16, which both ride devices run. Lint warns that 37 exists; that is expected.
        targetSdk = 36
        // 0.0.1 is for development builds.
        versionName = releaseVersion ?: "0.0.1"
        versionCode = versionCodeOf(releaseVersion ?: "0.0.1")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Installs beside the released app and never touches its data.
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // Tells a debug build from a released one.
        buildConfig = true
    }

    sourceSets {
        // MigrationTest reads the old database versions from here. Not part of the released app.
        // The 3D view, made by `npm run build` in world/. Without it the app builds too, and shows only the standard ride
        // screen. check-release.py makes sure that a release has it.
        getByName("main").assets.directories.add("$rootDir/../world/dist/app")
        getByName("debug").assets.directories.add("$projectDir/schemas")
        getByName("test").kotlin.directories.add("$projectDir/src/sharedTest/kotlin")
        getByName("androidTest").kotlin.directories.add("$projectDir/src/sharedTest/kotlin")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
    }
}

room3 {
    // Committed, so every later version can be tested against the ones before it.
    schemaDirectory("$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.framework)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.android)
    ksp(libs.androidx.room.compiler)

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Only for the emulator in GitHub Actions.
    androidTestImplementation(testFixtures(project(":core")))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    // Brings the test runner.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
