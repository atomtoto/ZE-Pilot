plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.atom.zepilot"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.atom.zepilot"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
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

    // The pictures Atom-Shared gives come in one size, the largest a screen shows.
    lint.disable += "IconMissingDensityFolder"

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Without this, the libraries would speak languages that the app does not.
    androidResources.localeFilters += listOf("en", "fr")

    // The vehicle definition both apps share.
    sourceSets["main"].assets.directories += rootDir.resolve("../Protocol/data").path

    testOptions.unitTests.all {
        it.systemProperty("zepilot.protocol", rootDir.resolve("../Protocol").path)
        it.inputs.dir(rootDir.resolve("../Protocol"))
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation.compose)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    debugImplementation(libs.compose.ui.tooling)
}
