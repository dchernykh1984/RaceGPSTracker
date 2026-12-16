import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.ksp)
}

// Release signing is driven entirely by environment variables so the keystore
// never lives in the repository. When they are absent (local dev, PR CI) the
// release build simply stays unsigned; the release workflow provides them from
// repository secrets.
val keystoreFile: String? = System.getenv("KEYSTORE_FILE")

// The site the release talks to; a debug build may name a test site instead (research R6).
val siteName = "universalbicycle.team"
val testSite: String? = providers.gradleProperty("racegpstracker.site").orNull

android {
    namespace = "com.dchernykh.racegpstracker"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dchernykh.racegpstracker"
        minSdk = 24
        targetSdk = 36

        // versionCode must increase monotonically for over-the-top installs; CI
        // feeds github.run_number. versionName is the human-readable release tag.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "0.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The site the app signs in at and sends to; its host is the app link's (R6).
        buildConfigField("String", "SITE_URL", "\"https://$siteName\"")
        manifestPlaceholders["siteScheme"] = "https"
        manifestPlaceholders["siteHost"] = siteName
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // A test site in the debug build alone (R6): -Pracegpstracker.site=http://10.0.2.2:8000
            // for the site run on the computer the emulator runs on.
            testSite?.let { site ->
                buildConfigField("String", "SITE_URL", "\"$site\"")
                manifestPlaceholders["siteScheme"] = site.substringBefore("://")
                manifestPlaceholders["siteHost"] = site.substringAfter("://").substringBefore("/").substringBefore(":")
            }
        }
        release {
            // Shrink and obfuscate with R8, and strip unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        // Fail the build on lint errors; warnings stay non-fatal.
        abortOnError = true
        warningsAsErrors = false
        // lintDebug in CI covers analysis; skip the duplicate release lint pass.
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

ksp {
    // Export the Room schema so the ride's durable data is reviewable and migratable.
    arg("room.schemaLocation", "$projectDir/schemas")
}

ktlint {
    android.set(true)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

kover {
    reports {
        filters {
            excludes {
                // Generated code, plus Compose UI / Android glue that unit tests do
                // not exercise (it is covered by the instrumented tests instead).
                classes(
                    "*.BuildConfig",
                    "*.R",
                    "*.R$*",
                    "com.dchernykh.racegpstracker.MainActivity*",
                    "com.dchernykh.racegpstracker.ComposableSingletons*",
                )
            }
        }
        verify {
            rule {
                // Domain logic is unit-tested; the bar is ChronometerAndroid's.
                minBound(65)
            }
        }
    }
}

// Pin transitive dependency versions for reproducible builds. Only the shipped
// and unit-test runtime classpaths are locked (Android's internal configurations
// are intentionally left out). Regenerate app/gradle.lockfile with the
// "Update lockfiles" workflow or `./gradlew :app:dependencies --write-locks`.
listOf(
    "debugRuntimeClasspath",
    "releaseRuntimeClasspath",
    "debugUnitTestRuntimeClasspath",
    "releaseUnitTestRuntimeClasspath",
).forEach { configurationName ->
    configurations.matching { it.name == configurationName }.configureEach {
        resolutionStrategy.activateDependencyLocking()
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.test.core.ktx)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
