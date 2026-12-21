plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.headwind"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.headwind"
        minSdk = 27
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

base { archivesName.set("alpha800-headwind") }

dependencies {
    implementation(project(":common"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
