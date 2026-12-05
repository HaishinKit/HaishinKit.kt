plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsKotlinAndroid)
}

val pagSource = file(providers.gradleProperty("pagSourceDir").get()).canonicalFile
require(
    pagSource.resolve("CMakeLists.txt").isFile &&
        pagSource.resolve("third_party/tgfx/CMakeLists.txt").isFile,
) { "Set -PpagSourceDir to a libpag checkout with its pinned source dependencies synced." }

android {
    namespace = "com.haishinkit.sample.pag"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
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
    sourceSets.getByName("main").java.srcDir(pagSource.resolve("android/libpag/src/main/java"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin.compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }

dependencies {
    implementation(project(":haishinkit"))
    implementation("androidx.activity:activity:${libs.versions.activityCompose.get()}")
    implementation(libs.androidx.core.ktx)
    // Required by libpag's native image codec (upstream android/libpag/build.gradle).
    implementation("androidx.exifinterface:exifinterface:1.3.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:${libs.versions.kotlinxCoroutinesCore.get()}")

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
