import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.alancruse.wallpaper"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alancruse.wallpaper"
        minSdk = 26
        targetSdk = 34
        val envVersionCode = System.getenv("VERSION_CODE")?.takeIf { it.isNotBlank() }?.toInt()
        val resolvedVersionCode = if (envVersionCode != null) maxOf(envVersionCode, 7) else 6
        val resolvedVersionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "3.5.0"
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        buildConfigField("String", "UPDATE_REPO", "\"mohammed-Araf/Wallpaper\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val releaseSigning = run {
        val envPath = System.getenv("RELEASE_KEYSTORE_PATH")
        val envStorePassword = System.getenv("RELEASE_STORE_PASSWORD")
        val envKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
        val envKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        if (!envPath.isNullOrBlank() && !envStorePassword.isNullOrBlank() &&
            !envKeyAlias.isNullOrBlank() && !envKeyPassword.isNullOrBlank()
        ) {
            signingConfigs.create("release") {
                storeFile = file(envPath)
                storePassword = envStorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
            }
        } else {
            val propsFile = File("${System.getProperty("user.home")}/.android/wallpaper-release/keystore.properties")
            if (propsFile.isFile) {
                val props = Properties().apply { propsFile.inputStream().use { load(it) } }
                val storeFileProp = props.getProperty("storeFile")?.trim()
                val storePassProp = props.getProperty("storePassword")?.trim()
                val keyAliasProp = props.getProperty("keyAlias")?.trim()
                val keyPassProp = props.getProperty("keyPassword")?.trim()
                if (!storeFileProp.isNullOrEmpty() && !storePassProp.isNullOrEmpty() &&
                    !keyAliasProp.isNullOrEmpty() && !keyPassProp.isNullOrEmpty()
                ) {
                    val ksFile = File(storeFileProp).let {
                        if (it.isAbsolute) it else File(propsFile.parentFile, storeFileProp)
                    }
                    signingConfigs.create("release") {
                        storeFile = ksFile
                        storePassword = storePassProp
                        keyAlias = keyAliasProp
                        keyPassword = keyPassProp
                    }
                } else {
                    null
                }
            } else {
                null
            }
        }
    }

    buildTypes {
        debug {
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
        }
        release {
            isMinifyEnabled = false
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Play services pulls in an old Fragment; registerForActivityResult needs 1.3+ (release lint).
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    
    // Firebase BoM
    implementation(platform("com.google.firebase:firebase-bom:34.9.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-database")
    implementation("com.google.firebase:firebase-storage")
    implementation("com.google.firebase:firebase-messaging")

    // Google Sign in (Credential Manager + Google ID)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.01.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
