import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Reference evaluator. Pure JVM: no Android, AOSP or hidden API may be added here.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

val goldenDir = rootProject.layout.projectDirectory.dir("contracts/golden/policy")

tasks.test {
    inputs.dir(goldenDir).withPropertyName("goldenVectors").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("golden.dir", goldenDir.asFile.absolutePath)
    testLogging { events("failed", "skipped") }
}
