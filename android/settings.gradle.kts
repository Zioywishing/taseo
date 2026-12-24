pluginManagement {
    val officialFirst = System.getenv("CI").equals("true", ignoreCase = true) ||
        System.getProperty("useOfficialRepos").equals("true", ignoreCase = true)
    repositories {
        if (officialFirst) {
            google()
            mavenCentral()
            gradlePluginPortal()
        } else {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/gradle-plugin")
            maven("https://maven.aliyun.com/repository/public")
            google()
            mavenCentral()
            gradlePluginPortal()
        }
    }
}

dependencyResolutionManagement {
    val officialFirst = System.getenv("CI").equals("true", ignoreCase = true) ||
        System.getProperty("useOfficialRepos").equals("true", ignoreCase = true)
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (officialFirst) {
            google()
            mavenCentral()
        } else {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/public")
            google()
            mavenCentral()
        }
    }
}

rootProject.name = "taseo"
include(":app")
