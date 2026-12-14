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
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-headwind") }

dependencies {
    implementation(project(":common"))
}
