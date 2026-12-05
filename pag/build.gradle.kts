plugins {
    id("maven-publish")
    alias(libs.plugins.jetbrainsDokka)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.jetbrainsKotlinAndroid)
}

val pagSource = file(providers.gradleProperty("pagSourceDir").get()).canonicalFile
require(
    pagSource.resolve("CMakeLists.txt").isFile &&
        pagSource.resolve("third_party/tgfx/CMakeLists.txt").isFile,
) { "Set -PpagSourceDir to a libpag checkout with its pinned source dependencies synced." }

android {
    namespace = "com.haishinkit.pag"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
        externalNativeBuild {
            cmake {
                arguments.addAll(
                    listOf(
                        "-DANDROID_STL=c++_static",
                        "-DPAG_USE_FFAVC=OFF",
                        "-DPAG_USE_LIBAVC=OFF",
                        "-DPAG_BUILD_TESTS=OFF",
                        "-DPAG_BUILD_SHARED=ON",
                    ),
                )
                targets.add("pag")
            }
        }
    }
    lint {
        lintConfig = file("lint.xml")
    }
    externalNativeBuild {
        cmake {
            path = pagSource.resolve("CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // Compile the Java bindings from the same source. Do not package upstream android/libpag/libs.
    sourceSets {
        getByName("main").java.srcDir(pagSource.resolve("android/libpag/src/main/java"))
    }

    publishing {
        singleVariant("release") { withSourcesJar() }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin.compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }

dependencies {
    api(project(":haishinkit"))
    implementation(libs.androidx.core.ktx)
    // Required by libpag's native image codec (upstream android/libpag/build.gradle).
    implementation("androidx.exifinterface:exifinterface:1.3.3")

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = rootProject.ext["PUBLISH_GROUP_ID"] as? String
                artifactId = "pag"
                version = rootProject.ext["PUBLISH_VERSION"] as? String
            }
        }
    }
}

dokka {
    dokkaSourceSets.configureEach {
        if (name == "main") {
            includes.from(project.layout.projectDirectory.file("module-docs.md"))
        } else {
            suppress.set(true)
        }
    }
}
