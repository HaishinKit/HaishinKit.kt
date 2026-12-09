// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.jetbrainsKotlinAndroid) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.jetbrainsDokka)
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization)
    id("maven-publish")
    id("org.jlleitschuh.gradle.ktlint") version "12.3.0" apply true
}

rootProject.ext["PUBLISH_GROUP_ID"] = "com.github.HaishinKit"
rootProject.ext["PUBLISH_VERSION"] = "0.17.0"

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")

    // Robolectric resolves Android framework JARs at test runtime, outside Gradle's repositories.
    val robolectricRepository = "robolectric.dependency.repo.url"
    tasks.withType<Test>().configureEach {
        systemProperty(
            robolectricRepository,
            providers.systemProperty(robolectricRepository).getOrElse("https://repo.maven.apache.org/maven2"),
        )
    }
}

dokka {
    dokkaSourceSets.configureEach {
        val moduleDocsFile = "module-docs.md"
        if (file(moduleDocsFile).exists()) {
            includes.from(moduleDocsFile)
        }
    }
    dokkaPublications.html {
        outputDirectory.set(rootDir.resolve("docs"))
        includes.from(project.layout.projectDirectory.file("README.md"))
    }
}

dependencies {
    dokka(project(":haishinkit:"))
    dokka(project(":mcp:"))
    dokka(project(":compose:"))
    dokka(project(":lottie:"))
    dokka(project(":rnnoise:"))
    dokka(project(":rtmp:"))
    dokka(project(":srt:"))
    dokka(project(":rtc:"))
    dokka(project(":vulkan:"))
}

if (findProject(":pag") != null) {
    dependencies { dokka(project(":pag")) }
}
