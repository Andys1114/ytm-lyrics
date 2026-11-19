plugins { id("com.android.application") }
val unsignedDebug = providers.gradleProperty("unsignedDebug").map { it.toBoolean() }.orElse(false)

android {
    enableKotlin = false
    buildFeatures { buildConfig = true }
    namespace = "dev.ytmlyrics"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.andys1114.ytmlyrics"
        minSdk = 36
        targetSdk = 36
        versionCode = 25
        versionName = "0.7.14"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs.getByName("debug") {
        // Fresh clones and CI can use Android's default debug signing.
        val localKey = rootProject.file(".tooling/debug.keystore")
        if (localKey.isFile) storeFile = localKey
    }
    buildTypes {
        getByName("debug") {
            // Allow maintainers to use the installed Release's key for on-device diagnosis.
            if (unsignedDebug.get()) signingConfig = null
        }
        getByName("release") { isMinifyEnabled = false }
    }
}
dependencies {
    implementation(project(":core"))
    compileOnly("io.github.libxposed:api:102.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}
