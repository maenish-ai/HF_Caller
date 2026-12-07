plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val hfCallerServiceBaseUrl = providers.gradleProperty("hfCallerServiceBaseUrl")
    .orElse(providers.environmentVariable("HF_CALLER_SERVICE_BASE_URL"))
    .getOrElse("")
val escapedServiceBaseUrl = hfCallerServiceBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.hfcaller"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hfcaller"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PHONE_SERVICE_BASE_URL", "\"$escapedServiceBaseUrl\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.googlecode.libphonenumber:libphonenumber:8.13.52")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
