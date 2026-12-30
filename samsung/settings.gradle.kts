pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
        // GitHub Packages needs a token with read:packages, even for public packages.
        for (repo in listOf("sesl-androidx", "sesl-material-components-android", "oneui-design")) {
            maven("https://maven.pkg.github.com/tribalfs/$repo") {
                credentials {
                    username = System.getenv("GH_USERNAME")
                    password = System.getenv("GH_ACCESS_TOKEN")
                }
            }
        }
    }
}
rootProject.name = "hyoshi-oneui"
include(":app")
