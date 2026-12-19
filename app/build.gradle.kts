plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zero.clean"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.giridharans1729.clean"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            // Compiler/build metadata is not needed at runtime.
            excludes += setOf(
                "kotlin-tooling-metadata.json",
                "kotlin/*.kotlin_builtins",
                "kotlin/**/*.kotlin_builtins",
                "META-INF/*.kotlin_module",
                "/META-INF/com/android/build/gradle/app-metadata.properties",
                "/META-INF/version-control-info.textproto"
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

val maxApkBytes = 1_000_000L

tasks.matching { it.name == "packageRelease" }.configureEach {
    doLast {
        val apk = layout.buildDirectory
            .file("outputs/apk/release/app-release-unsigned.apk")
            .get()
            .asFile
        if (apk.exists() && apk.length() > maxApkBytes) {
            throw GradleException(
                "${apk.name} is ${apk.length()} bytes; the 1 MB limit is $maxApkBytes bytes"
            )
        }
    }
}