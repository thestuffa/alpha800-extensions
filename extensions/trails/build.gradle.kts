plugins {
    id("com.android.application")
}

android {
    namespace = "alphaext.trails"
    compileSdk = 36

    defaultConfig {
        applicationId = "alphaext.trails"
        minSdk = 27
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Where the trail tiles are published (the GitHub Pages site of the trail-tiles repo). Override with
        // -PtrailTilesUrl=... for a local test server.
        val tilesUrl = providers.gradleProperty("trailTilesUrl").getOrElse("https://thestuffa.github.io/trail-tiles/v1/")
        buildConfigField("String", "TILES_URL", "\"$tilesUrl\"")
        // How far around the rider trails are loaded and drawn. Larger values are for testing only.
        val radius = providers.gradleProperty("trailRadiusM").getOrElse("1500")
        buildConfigField("double", "RADIUS_M", radius)
        buildConfigField("int", "MAX_LINES", providers.gradleProperty("trailMaxLines").getOrElse("120"))
        // Testing and screenshots only: "lat,lon,heading" makes the extension act as if the rider were there.
        val test = providers.gradleProperty("trailTestPosition").getOrElse("Double.NaN,Double.NaN,Double.NaN").split(",")
        buildConfigField("double", "TEST_LAT", test[0])
        buildConfigField("double", "TEST_LON", test[1])
        buildConfigField("double", "TEST_HEADING", test[2])
    }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

base { archivesName.set("alpha800-trails") }

dependencies {
    implementation(project(":common"))
    testImplementation("junit:junit:4.13.2")
}
