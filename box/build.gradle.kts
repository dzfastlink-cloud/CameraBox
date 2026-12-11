plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.camerabox.box"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.camerabox.box"
        minSdk = 26
        // 30 عمدًا: مكتبة UVC تنشئ PendingIntent بلا العلم الذي يفرضه أندرويد 12+ على targetSdk>=31
        targetSdk = 30
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.github.jiangdongguo.AndroidUSBCamera:libausbc:3.3.3")
}
