import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val versionProps = Properties().apply {
    val file = rootProject.file("../version.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

val vMajor = versionProps.getProperty("VERSION_MAJOR", "1").toInt()
val vMinor = versionProps.getProperty("VERSION_MINOR", "0").toInt()
val vPatch = versionProps.getProperty("VERSION_PATCH", "0").toInt()
val vCode = versionProps.getProperty("VERSION_CODE", "1").toInt()
val vName = "$vMajor.$vMinor.$vPatch"
val appBrandName = versionProps.getProperty("APP_NAME", "ScaleMind")
val appId = versionProps.getProperty("APPLICATION_ID", "com.samsarahomelab.scalemind")
val developerName = versionProps.getProperty("DEVELOPER_NAME", "Samsara HomeLab")

fun readGitShortHash(): String = try {
    val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.file(".."))
        .redirectErrorStream(true)
        .start()
    val out = proc.inputStream.bufferedReader().readText().trim()
    if (proc.waitFor() == 0 && out.matches(Regex("[0-9a-fA-F]{7,12}"))) out else "dev"
} catch (_: Exception) {
    "dev"
}

val gitCommit = readGitShortHash()

android {
    namespace = "com.scalemind.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = appId
        minSdk = 24
        targetSdk = 35
        versionCode = vCode
        versionName = vName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        buildConfigField("String", "APP_BRAND_NAME", "\"$appBrandName\"")
        buildConfigField("String", "DEVELOPER_NAME", "\"$developerName\"")
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core:scale-link"))
    implementation(project(":core:ui"))
    implementation(project(":core:ai"))
    implementation(project(":core:vision"))
    implementation(project(":core:data"))
    implementation(project(":feature:assistant"))
    implementation(project(":feature:cockpit"))
    implementation(project(":feature:barista"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.conscrypt.android)

    coreLibraryDesugaring(libs.android.desugar.jdk.libs)
    testImplementation(libs.junit)
}
