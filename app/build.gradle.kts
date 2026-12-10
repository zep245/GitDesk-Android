plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.zep245.gitdesk"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zep245.gitdesk"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // Fixed key so a new build installs over the old one (no uninstall needed).
    // The workflow decodes gitdesk.keystore.b64 into gitdesk.keystore.
    val keyFile = file("gitdesk.keystore")
    if (keyFile.exists()) {
        signingConfigs {
            getByName("debug") {
                storeFile = keyFile
                storePassword = "gitdesk123"
                keyAlias = "gitdesk"
                keyPassword = "gitdesk123"
            }
        }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/eclipse.inf",
                "plugin.properties", "about.html"
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r")
}
