plugins {
    id("com.android.library")
}

android {
    namespace = "alphaext.common"
    compileSdk = 36
    defaultConfig { minSdk = 27 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    api("com.xcadey:xcadey-sdk:${providers.gradleProperty("xcadeySdkVersion").get()}")
}
