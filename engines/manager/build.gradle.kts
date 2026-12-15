plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nightline.ng.engines.manager"
    compileSdk = 35
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    compileOnly(files("libs/ca.psiphon.aar"))
    implementation(project(":engines:api"))
    implementation(project(":Alan-Rip_Dpi"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
