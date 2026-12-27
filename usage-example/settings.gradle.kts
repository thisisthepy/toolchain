// usage-example/ is its own Gradle build (toolchain#22, #62), run with the repository's wrapper:
// ./gradlew -p usage-example …. It consumes python-multiplatform, which is built with Kotlin 2.4, so it uses
// that toolchain (gradle/libs.versions.toml here); the plugin in ../toolchain stays on
// its own Kotlin for its consumers. Plugins and libraries resolve from Maven Central once published,
// and fall back to mavenLocal while unreleased (publish them locally first; see AGENTS.md §16).
pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral {
            // `org.thisisthepy.compose.*:1.11.1-ext.2` POMs on Maven Central omit Gradle's
            // `published-with-gradle-metadata` marker comment, so Gradle must be told to read `.module`
            // metadata alongside `.pom` to resolve KMP platform variants and plugin runtime elements.
            metadataSources {
                gradleMetadata()
                mavenPom()
            }
        }
        gradlePluginPortal()
        // Everything thisisthepy builds comes from mavenLocal here, the fork's Compose Gradle plugins
        // (1.13.0-rc01-ext.2) included: Maven Central does not carry that version of them
        // (python-multiplatform#349). CI builds them with python-multiplatform's compose-plugins-local action.
        mavenLocal {
            content {
                includeGroupAndSubgroups("org.thisisthepy")
            }
        }
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral {
            // `org.thisisthepy.compose.*:1.11.1-ext.2` POMs on Maven Central omit Gradle's
            // `published-with-gradle-metadata` marker comment, so Gradle must be told to read `.module`
            // metadata alongside `.pom` to resolve KMP platform variants and plugin runtime elements.
            metadataSources {
                gradleMetadata()
                mavenPom()
            }
        }
        mavenLocal {
            content {
                includeGroupAndSubgroups("org.thisisthepy")
                // The fork's Compose libraries (`org.thisisthepy.compose.<module>`) come from Maven
                // Central. The group `org.thisisthepy.compose` itself stays here: the Compose plugin's
                // checkRuntime resolves its `gradle-plugin-internal-jdk-version-probe` from the project's
                // repositories, at the plugin's version, which only mavenLocal has.
                excludeGroupByRegex("org\\.thisisthepy\\.compose\\..*")
                excludeGroupAndSubgroups("org.thisisthepy.kotlin")
            }
        }
    }
}

rootProject.name = "usage-example"
// The Android application; the root project is the Kotlin Multiplatform library it depends on (toolchain#193).
include(":androidApp")
