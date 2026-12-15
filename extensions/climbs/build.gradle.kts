plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.climbs"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.climbs"
        minSdk = 27
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Where the road tiles are published (the GitHub Pages site of the trail-tiles repo). Override with
        // -ProadTilesUrl=... for a local test server.
        val tilesUrl = providers.gradleProperty("roadTilesUrl").getOrElse("https://thestuffa.github.io/trail-tiles/roads/v1/")
        buildConfigField("String", "TILES_URL", "\"$tilesUrl\"")
    }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-climbs") }

dependencies {
    implementation(project(":common"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
