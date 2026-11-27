pluginManagement {
    repositories {
        google()
        // Google's official mirror of Maven Central (avoids Central's HTTP 429 rate limiting on CI).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's official mirror of Maven Central (avoids Central's HTTP 429 rate limiting on CI).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "MyFinance"

include(
    ":core",
    ":domain",
    ":notifications",
    ":categorization",
    ":analytics",
    ":ai",
    ":data",
    ":security",
    ":backup",
    ":ui",
    ":app",
)
