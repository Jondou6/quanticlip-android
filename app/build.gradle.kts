import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from CI secrets; without them the release build is signed with the debug key.
val keyFile = System.getenv("QC_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }

// Saving to Dropbox signs in with this app key, from dropbox.com/developers/apps. It is public by design (the sign-in uses
// PKCE, so there is no secret), but an empty one leaves Dropbox out of the build.
val dropboxKey = (findProperty("quanticlip.dropboxKey") as String?)?.trim().orEmpty()

// Box and ShareFile sign in through our own small service (the connect folder), which holds their secrets.
val signIn = (findProperty("quanticlip.signIn") as String?)?.trim().orEmpty()
val signInPlaces = (findProperty("quanticlip.signInPlaces") as String?)?.trim().orEmpty()

android {
    namespace = "com.quantisheet.quanticast"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.quantisheet.quanticast"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2"
        buildConfigField("String", "DROPBOX_KEY", "\"$dropboxKey\"")
        buildConfigField("String", "SIGN_IN", "\"$signIn\"")
        buildConfigField("String", "SIGN_IN_PLACES", "\"$signInPlaces\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild { cmake { cppFlags += "-std=c++17" } }
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = keyFile
            storePassword = System.getenv("QC_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("QC_KEY_ALIAS")
            keyPassword = System.getenv("QC_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keyFile != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { animationsDisabled = true }
    // Test helpers used on the computer and on the emulator alike.
    sourceSets { listOf("test", "androidTest").forEach { getByName(it).kotlin.srcDir("src/sharedTest/java") } }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.07.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-ui:1.7.1")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
    implementation("com.google.zxing:core:3.5.3") // draws the square code a phone scans to sign a TV in
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // the real thing; Android's is a stub in unit tests
    androidTestImplementation(bom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
