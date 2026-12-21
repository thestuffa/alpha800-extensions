plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.service"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.service"
        minSdk = 27
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-service") }

dependencies {
    implementation(project(":common"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
