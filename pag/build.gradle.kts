import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.jvm.tasks.Jar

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

// Preserve upstream catalogs and component notices from the same checkout as the binary.
val pagNoticeFiles =
    mapOf(
        "libpag.txt" to "LICENSE.txt",
        "libpag-tgfx.txt" to "third_party/tgfx/LICENSE.txt",
        "libpag-lz4.txt" to "third_party/lz4/lib/LICENSE",
        "libpag-libyuv.txt" to "third_party/libyuv/LICENSE",
        "libpag-libyuv-PATENTS.txt" to "third_party/libyuv/PATENTS",
        "libpag-harfbuzz.txt" to "third_party/harfbuzz/COPYING",
        "libpag-rttr.txt" to "third_party/rttr/LICENSE.txt",
        "libpag-freetype.txt" to "third_party/tgfx/third_party/freetype/LICENSE.TXT",
        "libpag-freetype-FTL.txt" to "third_party/tgfx/third_party/freetype/docs/FTL.TXT",
        "libpag-freetype-BDF.txt" to "third_party/tgfx/third_party/freetype/src/bdf/README",
        "libpag-freetype-PCF.txt" to "third_party/tgfx/third_party/freetype/src/pcf/README",
        "libpag-freetype-pcfutil.txt" to "third_party/tgfx/third_party/freetype/src/pcf/pcfutil.c",
        "libpag-freetype-fthash.txt" to "third_party/tgfx/third_party/freetype/src/base/fthash.c",
        "libpag-libpng.txt" to "third_party/tgfx/third_party/libpng/LICENSE",
        "libpag-zlib.txt" to "third_party/tgfx/third_party/zlib/LICENSE",
        "libpag-pathkit.txt" to "third_party/tgfx/third_party/pathkit/LICENSE",
        "libpag-highway.txt" to "third_party/tgfx/third_party/highway/LICENSE",
        "libpag-highway-BSD3.txt" to "third_party/tgfx/third_party/highway/LICENSE-BSD3",
        "libpag-concurrentqueue.txt" to "third_party/tgfx/third_party/concurrentqueue/LICENSE.md",
        "libpag-expat.txt" to "third_party/tgfx/third_party/expat/expat/COPYING",
        "libpag-libjpeg-turbo.txt" to "third_party/tgfx/third_party/libjpeg-turbo/LICENSE.md",
        "libpag-libwebp.txt" to "third_party/tgfx/third_party/libwebp/COPYING",
        "libpag-libwebp-PATENTS.txt" to "third_party/tgfx/third_party/libwebp/PATENTS",
    )

abstract class PreparePagNotices : DefaultTask() {
    @get:Input
    abstract val notices: MapProperty<String, String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val noticeSources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val sources = notices.get()
        sources.values.forEach { source ->
            check(File(source).isFile) { "Missing PAG notice: $source. Sync the documented libpag source dependencies." }
        }
        val output = outputDirectory.get().asFile
        check(!output.exists() || output.deleteRecursively()) { "Cannot clear generated PAG notices." }
        sources.forEach { (name, source) ->
            val target = output.resolve("licenses/$name")
            target.parentFile.mkdirs()
            if (name == "libpag-freetype-fthash.txt" || name == "libpag-freetype-pcfutil.txt") {
                // FreeType keeps these implementations' separate permissions in their source headers.
                val header = File(source).readText().substringBefore("#include", "")
                val hasPermission = header.contains("Permission is hereby granted") || header.contains("Permission to use")
                check(header.contains("Copyright") && hasPermission) {
                    "Missing FreeType permission notice header: $source"
                }
                target.writeText(header)
            } else {
                File(source).copyTo(target)
            }
        }
    }
}

val preparePagNotices =
    tasks.register<PreparePagNotices>("preparePagNotices") {
        notices.set(pagNoticeFiles.mapValues { (_, source) -> pagSource.resolve(source).absolutePath })
        noticeSources.from(pagNoticeFiles.values.map { pagSource.resolve(it) })
        notices.put("haishinkit-pag.txt", rootProject.file("LICENSE.md").absolutePath)
        noticeSources.from(rootProject.file("LICENSE.md"))
        outputDirectory.set(layout.buildDirectory.dir("generated/pagNotices"))
    }

android {
    namespace = "com.haishinkit.pag"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86") }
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
                // JitPack publishes stripped AARs, so omit debug info at compile time.
                if (providers.environmentVariable("JITPACK").orNull == "true") {
                    arguments.add("-DCMAKE_C_FLAGS_RELWITHDEBINFO=-O2 -g0 -DNDEBUG")
                    arguments.add("-DCMAKE_CXX_FLAGS_RELWITHDEBINFO=-O2 -g0 -DNDEBUG")
                }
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
    testImplementation(libs.robolectric)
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

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(preparePagNotices, PreparePagNotices::outputDirectory)
    }
}

// Source distributions carry the same notices as the binary AAR.
tasks.withType<Jar>().configureEach {
    if (name == "releaseSourcesJar") {
        from(preparePagNotices.flatMap { it.outputDirectory }) { into("META-INF/haishinkit-pag") }
        from(layout.projectDirectory.dir("src/main/assets")) {
            include("licenses/libpag*.txt")
            into("META-INF/haishinkit-pag")
        }
    }
}
