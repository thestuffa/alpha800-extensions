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
include(":common")

// Every folder in extensions/ with a build.gradle.kts is an extension module, named after its folder
// (":trails" for extensions/trails).
file("extensions").listFiles()
    ?.filter { File(it, "build.gradle.kts").exists() }
    ?.sortedBy { it.name }
    ?.forEach { dir ->
        include(":${dir.name}")
        project(":${dir.name}").projectDir = dir
    }
