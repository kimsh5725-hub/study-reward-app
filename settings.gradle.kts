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
        google()
        mavenCentral()
        // Naver Map Android SDK (위치 MVP).
        maven { url = uri("https://repository.map.naver.com/archive/maven") }
    }
}
rootProject.name = "StudyReward"
include(":app")
