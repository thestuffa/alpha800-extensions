pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            url = uri(providers.gradleProperty("xcadeySdkRepository").getOrElse("maven"))
            content { includeGroup("com.xcadey") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "alpha800-extensions"
include(":common", ":headwind", ":trails")
// Work in progress, not published yet.
if (file("routegraph").exists()) include(":routegraph")
