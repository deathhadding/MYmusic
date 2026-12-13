plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.my.music"
    compileSdk = 34
    defaultConfig { applicationId = "com.my.music"; minSdk = 26; targetSdk = 34; versionCode = 2; versionName = "2.0" }
    signingConfigs { getByName("debug") { storeFile = file("debug.p12"); storePassword = "android"; keyAlias = "mymusic"; keyPassword = "android"; storeType = "pkcs12" } }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
}
