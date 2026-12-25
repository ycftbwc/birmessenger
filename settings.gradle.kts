pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        maven {
            url = uri("https://download.linphone.org/releases/maven_repository")
            content {
                includeGroupByRegex("org\\.linphone.*")
            }
        }
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroupByRegex("com\\.github\\.(FossifyOrg|smswithoutborders).*")
                includeGroupByRegex("com\\.github\\.davidliu.*")
                includeGroupByRegex("org\\.fossify.*")
            }
        }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "BirMessenger"

include(":app")
include(":core:model")
include(":core:common")
include(":core:domain")
include(":core:protocol-api")
include(":core:security")
include(":core:database")
include(":core:designsystem")
include(":core:service")
include(":core:telecom")
include(":protocol:fake")
include(":protocol:matrix")
include(":protocol:xmpp")
include(":protocol:irc")
include(":protocol:deltachat")
include(":protocol:email")
include(":protocol:sms")
include(":protocol:sip")
include(":protocol:mumble")
include(":feature:inbox")
include(":feature:contacts")
include(":feature:conversation")
include(":feature:onboarding")
