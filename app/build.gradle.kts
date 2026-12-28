import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
}

// Debug builds can run against another webapp: `-PbaseUrl=https://app.local.fylla.dev:5002/`
val debugBaseUrl = (findProperty("baseUrl") as String?) ?: "https://daily.dev/"

// And native code against another API: `-PapiUrl=http://10.0.2.2:5000/`
val debugApiUrl = (findProperty("apiUrl") as String?) ?: "https://api.daily.dev/"

// And replies to direct messages through another chat server: `-PchatUrl=ws://10.0.2.2:5280/ws`
val debugChatUrl = (findProperty("chatUrl") as String?) ?: "wss://chat.daily.dev/ws"

android {
    namespace = "dev.daily"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.daily"
        minSdk = 26
        targetSdk = 36
        // In gradle.properties, as the watch app has the same one.
        versionCode = (property("dailyVersion") as String).toInt()
        versionName = property("dailyVersion") as String

        buildConfigField("String", "BASE_URL", "\"https://daily.dev/\"")
        buildConfigField("String", "API_URL", "\"https://api.daily.dev/\"")
        buildConfigField("String", "CHAT_URL", "\"wss://chat.daily.dev/ws\"")
        // The site's own client (GOOGLE_CLIENT_ID in daily-api), not the one in
        // google-services.json: the API turns down tokens made for any other.
        buildConfigField(
            "String",
            "GOOGLE_SERVER_CLIENT_ID",
            "\"750405661228-ggpa80hfepftfba331k1m5ll8srlft36.apps.googleusercontent.com\"",
        )
        // The app the API sends mobile pushes to; iOS registers with it too.
        buildConfigField("String", "ONESIGNAL_APP_ID", "\"94045faf-ffdd-4079-a793-6ccaca80e265\"")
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
        debug {
            buildConfigField("String", "BASE_URL", "\"$debugBaseUrl\"")
            buildConfigField("String", "API_URL", "\"$debugApiUrl\"")
            buildConfigField("String", "CHAT_URL", "\"$debugChatUrl\"")
        }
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
        buildConfig = true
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
    val firebase = file("google-services.json")
    doLast {
        if (!isSigned) throw GradleException("No dailyKeystore: see Release in the README")
        // The real one has our project in it.
        if (!firebase.readText().contains("devkit-prod")) {
            throw GradleException("app/google-services.json is not the one of devkit-prod")
        }
    }
}
tasks.matching { it.name == "packageReleaseBundle" }.configureEach { dependsOn(checkRelease) }

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.browser:browser:1.9.0")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.wear:wear-remote-interactions:1.2.0")
    implementation("androidx.webkit:webkit:1.14.0")
    // The newest OneSignal allows, which shows every push through it.
    //noinspection GradleDependency
    implementation("androidx.work:work-runtime-ktx:2.8.1")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    implementation(platform("com.google.firebase:firebase-bom:34.3.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.facebook.android:facebook-core:18.1.3")
    implementation("com.facebook.android:facebook-applinks:18.1.3")
    implementation("com.onesignal:OneSignal:5.4.0")
    // For the chat server's WebSocket. From 5.5 on it needs compileSdk 37.
    //noinspection NewerVersionAvailable
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core-ktx:1.7.0")
    //noinspection GradleDependency
    testImplementation("androidx.work:work-testing:2.8.1")
    //noinspection NewerVersionAvailable
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.4.0")
}
