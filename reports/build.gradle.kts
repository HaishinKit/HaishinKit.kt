plugins {
    kotlin("jvm")
    alias(libs.plugins.jetbrainsDokka)
}

dokka {
    dokkaSourceSets.named("main") {
        skipEmptyPackages.set(false)
        includes.from(layout.projectDirectory.file("streaming-compatibility.md"))
    }
}
