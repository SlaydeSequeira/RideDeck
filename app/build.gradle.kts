plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Spotify Developer Dashboard registration. The Client ID is public by design.
// Both values must match what is entered in the dashboard exactly.
val spotifyClientId = "07220401079a4c718ce4fccd81eb59d3"
val spotifyRedirectUri = "com.example.myapplication://callback"

android {
    namespace = "com.example.myapplication"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.myapplication"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        buildConfigField("String", "SPOTIFY_REDIRECT_URI", "\"$spotifyRedirectUri\"")
        // The manifest needs the same redirect address, split into its parts.
        val redirect = uri(spotifyRedirectUri)
        manifestPlaceholders["spotifyRedirectScheme"] = redirect.scheme
        manifestPlaceholders["spotifyRedirectHost"] = redirect.host
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Map: MapLibre renders OpenStreetMap-based vector tiles; no API key needed.
    implementation(libs.maplibre)

    // Spotify App Remote SDK (not published to Maven; downloaded from
    // github.com/spotify/android-sdk releases) and the JSON library it needs.
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation(libs.gson)
    // Spotify's sign-in library: shows the "allow this app" screen.
    implementation(libs.spotify.auth)

    // Camera tiles: CameraX opens the phone's cameras and its PreviewView draws the live picture.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
