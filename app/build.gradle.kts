plugins {
    id("com.android.application")
}
android {
    namespace = "org.authchain.mobile"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.authchain.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
