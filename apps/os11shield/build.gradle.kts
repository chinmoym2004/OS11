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

// The packet forwarder needs Go 1.27.5 and the NDK, so it is built on request: -Pos11.forwarder
// Without it the app is complete, except that turning the forwarder on fails.
if (providers.gradleProperty("os11.forwarder").isPresent) {
    android.ndkVersion = "28.2.13676358"
    androidComponents.onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val build = tasks.register<BuildForwarder>("build${name}Forwarder") {
            source.from(
                fileTree(rootDir.resolve("native/forwarder")) {
                    include("*.go", "*.c", "*.h", "go.mod", "go.sum", "build.sh")
                    exclude("*_test.go")
                },
            )
            script.set(rootDir.resolve("native/forwarder/build.sh"))
            ndk.set(androidComponents.sdkComponents.ndkDirectory)
            ndkVersion.set(android.ndkVersion)
        }
        checkNotNull(variant.sources.jniLibs).addGeneratedSourceDirectory(build, BuildForwarder::output)
    }
}

/** Runs native/forwarder/build.sh, which calls Go. */
abstract class BuildForwarder @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: ConfigurableFileCollection

    @get:Internal
    abstract val script: RegularFileProperty

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        exec.exec {
            commandLine("bash", script.get().asFile.path, output.get().asFile.path)
            environment("ANDROID_NDK", ndk.get().asFile.path)
        }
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
