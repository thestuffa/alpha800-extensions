plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.descent"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.descent"
        minSdk = 27
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-descent") }

dependencies {
    implementation(project(":common"))
    testImplementation("junit:junit:4.13.2")
}
