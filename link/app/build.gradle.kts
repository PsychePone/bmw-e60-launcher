plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// E60 Link – aplikacja na telefon: trasa i muzyka z telefonu same w aucie (docs/14-e60-link.md).
android {
    namespace = "pl.grabiec.e60link"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.grabiec.e60link"
        minSdk = 29
        targetSdk = 35
        versionCode = 15
        versionName = "0.15"
    }

    // Podpis wydań: klucz poza repo (C:/Users/<user>/.android/e60link-release.jks), hasła w ~/.gradle/gradle.properties.
    // Stały klucz = aktualizacje bez odinstalowania (AppUpdater) i jedna tożsamość aplikacji dla Androida.
    val storeFile = providers.gradleProperty("E60LINK_STORE_FILE").orNull
    signingConfigs {
        if (storeFile != null) create("release") {
            this.storeFile = file(storeFile)
            storePassword = providers.gradleProperty("E60LINK_STORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("E60LINK_KEY_ALIAS").get()
            keyPassword = providers.gradleProperty("E60LINK_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (storeFile != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // protokół wspólny z launcherem (parowanie, szyfrowanie)
    sourceSets["main"].java.srcDir("../../linkproto/src/main/kotlin")
    sourceSets["test"].java.srcDir("../../linkproto/src/test/kotlin")
    // symulator radia (RadioSim): -Dsim=<IP telefonu> -Dsimlog=<plik>
    testOptions.unitTests.all {
        it.systemProperty("sim", System.getProperty("sim") ?: "")
        it.systemProperty("simlog", System.getProperty("simlog") ?: "")
        it.outputs.upToDateWhen { false }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.13.1")
    // dostęp do ukrytego TetheringManager – hotspot włączany sam (Hotspot.kt); LSPosed, Apache 2.0, zgoda autora 25.11.2026
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
