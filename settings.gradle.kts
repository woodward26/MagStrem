pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MagStremAI"

include(":app")

include(":core:model")
include(":core:common")
include(":core:matching")
include(":core:native")
include(":core:playback")
include(":core:recommendations")
include(":core:database")
include(":core:datastore")
include(":core:designsystem")
include(":core:player")
include(":core:mpv")
include(":core:data")

include(":data:playlists")
include(":data:xmltv")
include(":data:xtream")
include(":data:metadata")
include(":data:mediaservers")
include(":data:sports")
include(":data:recording")
include(":data:addons")
include(":data:companion")
include(":data:wetrakr")

include(":feature:home")
include(":feature:livetv")
include(":feature:settings")
include(":feature:profiles")
include(":feature:epg")
include(":feature:search")
include(":feature:library")
include(":feature:details")
include(":feature:vod")
include(":feature:sports")
