plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("app.cash.paparazzi")
}
android {
    namespace = "pl.grabiec.e60launcher"
    compileSdk = 35
    defaultConfig {
        applicationId = "pl.grabiec.e60launcher"
        minSdk = 28
        targetSdk = 35
        versionCode = 22
        versionName = "0.22"
        // Domyślnie tylko radio (arm64-v8a) i emulator (x86_64) – jedno APK dla obu, ten sam kod; odpadają
        // armeabi-v7a i x86 (~35 MB bibliotek MapLibre i Filamentu, których nic nie używa; docs/09).
        // Jedno ABI (np. tylko radio): ./gradlew assembleDebug -Pabi=arm64-v8a
        ndk { abiFilters += ((project.findProperty("abi") as String?) ?: "arm64-v8a,x86_64").split(",") }
    }
    buildTypes {
        release { isMinifyEnabled = false }
        // Wydanie na GitHub (publiczne repo bmw-e60-launcher, auto-aktualizacja – Updater.kt): jak debug (ten sam
        // klucz co launcher na radiu), ale BEZ modelu 3D auta (cudzy mod, nie wolno go rozpowszechniać) i renderów
        // z niego. Model leży na radiu osobno: /sdcard/Android/data/pl.grabiec.e60launcher/files/car|seat/*.glb
        // (CarScene.readAsset). Budowanie: ./gradlew assembleGithub -Pabi=arm64-v8a
        create("github") { initWith(getByName("debug")); matchingFallbacks += "debug" }
    }
    // Model 3D i rendery z niego (src/model) – w buildach lokalnych, nie w wydaniu na GitHub
    sourceSets["debug"].assets.srcDir("src/model/assets")
    sourceSets["debug"].res.srcDir("src/model/res")
    sourceSets["release"].assets.srcDir("src/model/assets")
    sourceSets["release"].res.srcDir("src/model/res")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // E60 Link – protokół wspólny z aplikacją na telefon (docs/14)
    sourceSets["main"].java.srcDir("../../linkproto/src/main/kotlin")
}
dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.maplibre.gl:android-sdk:12.3.1")
    // klient adb (TCP 127.0.0.1:5555) – start helpera Map bez su, docs/09 punkt 8
    implementation("dev.mobile:dadb:1.2.10")
    // Render auta na zywo. Od 1.76.0 Filament wymaga compileSdk 37 (aar-metadata),
    // a AGP 8.13.2 obsluguje najwyzej 36 - podbicie AGP to duza, kaskadowa zmiana.
    // 1.75.1 nie ma wymogu compileSdk i ma wszystko, czego uzywa CarScene.kt
    // (HDRLoader, IBLPrefilterContext, ToneMapper.Agx, TextureView, Draco).
    val filament = "1.75.1"
    implementation("com.google.android.filament:filament-android:$filament")
    implementation("com.google.android.filament:gltfio-android:$filament")
    implementation("com.google.android.filament:filament-utils-android:$filament")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // prawdziwe org.json w testach JVM (w android.jar to atrapy)
}
