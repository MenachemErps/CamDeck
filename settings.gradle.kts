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
        // The MP3 encoder wrapper (TAndroidLame, for the optional Convert to MP3) is published on JitPack, so only its group is taken
        // from there. The address is put together from pieces on purpose (AGENTS.md, "Web addresses in source files").
        maven {
            url = uri("https://" + listOf("jitpack", "io").joinToString("."))
            content { includeGroup("com.github.naman14") }
        }
    }
}
rootProject.name = "CamDeck"
include(":app")
