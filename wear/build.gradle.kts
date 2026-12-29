import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The watch app. No Firebase here, so it builds without google-services.json.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.daily.watch"
    compileSdk = 36

    defaultConfig {
        // The phone app's: the two find each other by it, and by the key they
        // are signed with.
        applicationId = "dev.daily"
        minSdk = 30
        targetSdk = 36
        versionCode = (property("dailyVersion") as String).toInt() +
            (property("dailyWearVersionOffset") as String).toInt()
        versionName = property("dailyVersion") as String
    }

    signingConfigs {
        create("release") {
            // Set in ~/.gradle/gradle.properties, never in the repo.
            val store = findProperty("dailyKeystore") as String?
            if (store != null) {
                storeFile = file(store)
                storePassword = findProperty("dailyKeystorePassword") as String?
                keyAlias = (findProperty("dailyKeyAlias") as String?) ?: "android"
                keyPassword = findProperty("dailyKeyPassword") as String?
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (findProperty("dailyKeystore") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// A bundle is what goes to Google Play, so it must not come from a setup that
// is only good for building.
val checkRelease by tasks.registering {
    val isSigned = findProperty("dailyKeystore") != null
    doLast {
        if (!isSigned) throw GradleException("No dailyKeystore: see Release in the README")
    }
}
tasks.matching { it.name == "packageReleaseBundle" }.configureEach { dependsOn(checkRelease) }

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.wear.compose:compose-foundation:1.6.2")
    implementation("androidx.wear.compose:compose-material3:1.6.2")
    implementation("androidx.wear.compose:compose-navigation:1.6.2")
    implementation("androidx.wear.protolayout:protolayout-material3:1.4.2")
    implementation("androidx.wear.tiles:tiles:1.6.2")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.3.0")
    implementation("androidx.wear:wear-remote-interactions:1.2.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}
