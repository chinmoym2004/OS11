import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

// A test bench, never a product. It has no release signing and is not part of OS11Shield.
android {
    namespace = "com.aaditech.os11.packetlab"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aaditech.os11.packetlab"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "lab"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures {
        aidl = true
    }

    // Written by ../build.sh
    sourceSets.getByName("main").jniLibs.directories.add("build/native")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = true
        disable += setOf(
            "OldTargetApi", "AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable",
            // Installed by adb and started by tests only.
            "MissingApplicationIcon",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
