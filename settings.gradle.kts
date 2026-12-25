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
        val sdkRepository = providers.gradleProperty("sdkRepository")
        if (sdkRepository.isPresent) {
            exclusiveContent {
                forRepository { maven { url = uri(sdkRepository.get()) } }
                filter { includeGroup("app.organicmaps.sdk") }
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "OpenMapWatch-OM"
include(":app")
