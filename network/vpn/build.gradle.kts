plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    // Reified Json.decodeFromString<...> for the @Serializable engine models.
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.nightline.ng.network.vpn"
    compileSdk = 35
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":engines:api"))
    implementation(project(":engines:manager"))
    implementation(project(":Alan-Rip_Dpi"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
