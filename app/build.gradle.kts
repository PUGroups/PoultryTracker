plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "com.poultry.tracker"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.poultry.tracker"
        minSdk = 24; targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.0"
    }
    // توقيع ثابت: نفس المفتاح دائماً حتى يتم التحديث فوق النسخة القديمة دون تعارض
    val ksFile = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (ksFile != null) create("release") {
            storeFile = file(ksFile)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (ksFile != null) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".dev"   // نسخة التطوير تُثبَّت بجانب النهائية
            versionNameSuffix = "-dev"
            if (ksFile != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }

    // نسختان: صاحب العمل (كاملة) والعامل (بدون الأموال والحذف والناقص)
    flavorDimensions += "role"
    productFlavors {
        create("owner") {
            dimension = "role"
            buildConfigField("boolean", "IS_OWNER", "true")
            resValue("string", "app_name", "متابعة الدواجن")
        }
        create("worker") {
            dimension = "role"
            applicationIdSuffix = ".worker"
            versionNameSuffix = "-worker"
            buildConfigField("boolean", "IS_OWNER", "false")
            resValue("string", "app_name", "الدواجن - العامل")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
}
