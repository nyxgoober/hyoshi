import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

val repo = rootDir.parentFile

// Reuse the repo's Python core, bases, ffmpeg and icons instead of duplicating them.
val stagePython by tasks.registering(Sync::class) {
    from(repo.resolve("core")) { include("hyoshi/**", "gs6_api.py"); exclude("**/__pycache__/**") }
    from(repo.resolve("core/shims"))
    from(repo.resolve("core/upstream")) { include("*.py") }
    into(layout.buildDirectory.dir("stage/python"))
}
val stageAssets by tasks.registering(Sync::class) {
    from(repo.resolve("core/upstream/bases")) { into("bases") }
    into(layout.buildDirectory.dir("stage/assets"))
}

android {
    namespace = "us.crafties.hyoshi"
    compileSdk = 37
    defaultConfig {
        applicationId = "us.crafties.hyoshi.oneui"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_24
        targetCompatibility = JavaVersion.VERSION_24
    }
    packaging { jniLibs { useLegacyPackaging = true } }
    // Same release keystore as the Flutter app (release.yml); unsigned when env vars are absent.
    val keystorePath = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        if (keystorePath != null) {
            getByName("release") {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    sourceSets["main"].apply {
        jniLibs.srcDir(repo.resolve("flutter/android_overlay/jniLibs"))
        res.srcDir(repo.resolve("flutter/android_overlay/res"))
        assets.srcDir(layout.buildDirectory.dir("stage/assets").get().asFile)
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_24) } }

chaquopy {
    defaultConfig {
        version = "3.13"
        buildPython("python3")
        extractPackages("archspec")
        pip {
            options("--find-links", rootProject.file("wheels").absolutePath)
            install("-r", repo.resolve("core/requirements/android.txt").absolutePath)
        }
    }
    sourceSets.getByName("main") {
        setSrcDirs(listOf(layout.buildDirectory.dir("stage/python").get().asFile))
    }
}

tasks.configureEach {
    if (name != "stagePython" && name.endsWith("PythonSources")) dependsOn(stagePython)
    if (name != "stageAssets" && (name.endsWith("Assets") || name.contains("lint", ignoreCase = true))) dependsOn(stageAssets)
}

// SESL replaces these AndroidX and Material artifacts; both on the classpath means duplicate classes.
configurations.configureEach {
    for (m in listOf("core", "core-ktx", "fragment", "fragment-ktx", "customview", "coordinatorlayout",
        "drawerlayout", "viewpager", "viewpager2", "appcompat", "preference", "recyclerview",
        "slidingpanelayout", "swiperefreshlayout")) exclude(group = "androidx.$m", module = m)
    exclude(group = "androidx.core", module = "core")
    exclude(group = "androidx.core", module = "core-ktx")
    exclude(group = "androidx.fragment", module = "fragment-ktx")
    exclude(group = "com.google.android.material", module = "material")
}

dependencies {
    implementation("io.github.tribalfs:oneui-design:0.10.1+oneui9")
}
