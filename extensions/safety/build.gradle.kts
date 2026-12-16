plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.safety"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.safety"
        minSdk = 27
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // The live tracking page; override with -PtrackUrl=... for a fork.
        val trackUrl = (project.findProperty("trackUrl") as String?)
            ?: "https://thestuffa.github.io/alpha800-extensions/track/"
        buildConfigField("String", "TRACK_URL", "\"$trackUrl\"")
    }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-safety") }

dependencies {
    implementation(project(":common"))
    // QR code for the contact link (MIT).
    implementation("io.nayuki:qrcodegen:1.8.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
