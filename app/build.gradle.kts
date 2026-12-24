plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.galanthusstudio.nauta"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.galanthusstudio.nauta"
        minSdk = 26
        targetSdk = 35
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.0.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += ((findProperty("abi") as String?) ?: "arm64-v8a").split(",") }
    }
    // Chiave fissa: gli aggiornamenti si installano sopra la versione precedente.
    // La chiave NON è nel repository: su GitHub arriva dai segreti NAUTA_KEYSTORE_B64 e NAUTA_KEYSTORE_PASSWORD.
    val ksPass = System.getenv("NAUTA_KEYSTORE_PASSWORD").orEmpty()
    val ksFile = file("nauta.keystore")
    val hasKey = ksPass.isNotEmpty() && ksFile.exists()
    signingConfigs { if (hasKey) create("fixed") { storeFile = ksFile; storePassword = ksPass; keyAlias = "nauta"; keyPassword = ksPass } }
    buildTypes {
        debug { if (hasKey) signingConfig = signingConfigs.getByName("fixed") }
        release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt")); signingConfig = if (hasKey) signingConfigs.getByName("fixed") else signingConfigs.getByName("debug") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("org.maplibre.gl:android-sdk:11.13.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
}
