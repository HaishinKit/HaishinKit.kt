plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsKotlinAndroid)
    alias(libs.plugins.compose.compiler)
}

// Resource-backed license tests need the app manifest (API 29); existing JVM tests
// deliberately cover API 28 without it. Run separately with -PlicenseUiTests=true.
val pagAvailable = rootProject.findProject(":pag") != null

val licenseUiTests = providers.gradleProperty("licenseUiTests").orElse("false").map(String::toBoolean).get()

android {
    namespace = "com.haishinkit.app"
    compileSdk = 37

    defaultConfig {
        buildConfigField("boolean", "PAG_AVAILABLE", pagAvailable.toString())
        if (pagAvailable) ndk { abiFilters.add("arm64-v8a") }
        applicationId = "com.haishinkit.app"
        minSdk = 29
        targetSdk = 37
        versionCode = providers.gradleProperty("appVersionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("appVersionName").orElse("1.0").get()
        buildConfigField("boolean", "VQMETRIX_AVAILABLE", (rootProject.findProject(":vqmetrix-example") != null).toString())

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        if (providers.environmentVariable("APK_KEYSTORE_PATH").isPresent) {
            create("distribution") {
                storeFile = file(providers.environmentVariable("APK_KEYSTORE_PATH").get())
                storePassword = providers.environmentVariable("APK_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("APK_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("APK_KEY_PASSWORD").get()
            }
        }
    }

    testBuildType = "uiTest"
    testOptions {
        unitTests.isIncludeAndroidResources = licenseUiTests
        unitTests.all { test ->
            if (licenseUiTests) {
                test.include("**/LicenseCatalogTest.class", "**/LicenseScreenTest.class")
            } else {
                test.exclude("**/LicenseCatalogTest.class", "**/LicenseScreenTest.class")
            }
        }
    }
    sourceSets.getByName("main").java.srcDir(if (pagAvailable) "src/pag/java" else "src/noPag/java")
    if (pagAvailable) sourceSets.getByName("test").java.srcDir("src/pagTest/java")
    sourceSets.getByName("androidTest").assets.srcDir("../haishinkit/src/androidTest/assets")

    buildTypes {
        configureEach {
            // Exercise consumer rules during development as well as distribution.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            // AGP disables optimization/obfuscation for debuggable apps.
            isDebuggable = false
            proguardFiles("proguard-debug.pro")
        }
        // White-box Compose tests call internals removed by whole-app optimization.
        create("uiTest") {
            initWith(getByName("debug"))
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += "debug"
        }
        release {
            signingConfig = signingConfigs.findByName("distribution")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(
                org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17,
            )
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // Netty's per-JAR indexes are not used in an APK; retain all module version entries.
            excludes += "/META-INF/INDEX.LIST"
            merges += "/META-INF/io.netty.versions.properties"
        }
        jniLibs.keepDebugSymbols += "**/libhksrt.so"
    }
}

androidComponents {
    // Keep sample host tests enabled for the optimized debug build too.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        (variant as com.android.build.api.variant.HasUnitTestBuilder).enableUnitTest = true
    }
}

dependencies {

    if (rootProject.findProject(":vqmetrix-example") != null) {
        implementation(project(":vqmetrix-example"))
    }
    implementation(project(":haishinkit"))
    implementation(project(":rnnoise"))
    implementation(project(":vulkan"))
    implementation(project(":rtmp"))
    implementation(project(":srt"))
    implementation(project(":rtc"))
    if (pagAvailable) implementation(project(":pag"))
    implementation(project(":lottie"))
    implementation(libs.lottie)
    implementation(project(":compose"))
    implementation(libs.accompanist.permissions)
    implementation(libs.accompanist.pager.indicators)
    implementation(libs.material)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    implementation(project(":mcp"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mcp.client)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.okhttp)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    add("uiTestImplementation", libs.androidx.ui.test.manifest)
    // LeakCanary rejects non-debuggable APKs; keep it with the debugger test build.
    add("uiTestImplementation", libs.leakcanary.android)
}
