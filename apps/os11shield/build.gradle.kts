import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.aaditech.os11shield"
    compileSdk = 37

    defaultConfig {
        // Proposed ID. Confirm ownership before publishing: it cannot change afterwards.
        applicationId = "com.aaditech.os11shield"
        // API 29 is the first level with ConnectivityManager.getConnectionOwnerUid.
        minSdk = 29
        // Target 37 adds the ACCESS_LOCAL_NETWORK runtime permission. Move up once the VPN
        // forwarder is tested with it: docs/development/risk-register.md
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-phase0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Release is unsigned on purpose. No signing configuration belongs in this file.
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = true
        // Deliberate, see targetSdk. The others report versions that are pinned by hand.
        disable += setOf("OldTargetApi", "AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(project(":modules:policy"))
    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
