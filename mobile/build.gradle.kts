import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** Release signing from WEARCODE_SIGNING (a properties file) or ~/.config/t3-watch/signing.properties. */
val releaseSigning: Properties? = (System.getenv("WEARCODE_SIGNING") ?: "${System.getProperty("user.home")}/.config/t3-watch/signing.properties")
    .let(::File).takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.leynier.wearcode.mobile"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Must match the watch app (:app): the Data Layer only connects apps with the same id and key.
        applicationId = "io.github.yacobby.t3watch"
        // Android 12: TLS key export (SSLSockets), which pairing with the watch's adbd needs.
        minSdk = 31
        targetSdk = 37
        // build.sh sets these.
        versionCode = System.getenv("WEARCODE_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("WEARCODE_VERSION_NAME") ?: "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The barcode scanner brings native code for every processor; phones with Android 12+ are 64-bit.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        releaseSigning?.let { props ->
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigning != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

/** Copies the watch APK of the same build type into this app, which installs and updates it. */
abstract class BundleWatchApp : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apks: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        apks.singleFile.copyTo(output.file("watch.apk").get().asFile, overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val type = variant.buildType!!
        val name = type.replaceFirstChar(Char::uppercase)
        val bundle = tasks.register<BundleWatchApp>("bundle${name}WatchApp") {
            dependsOn(":app:assemble$name")
            apks.from(rootProject.file("app/build/outputs/apk/$type/app-$type.apk"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleWatchApp::output)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.play.wearable)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // Bundled model: scanning works offline and without a Play services module download.
    implementation(libs.mlkit.barcode)

    testImplementation(libs.junit)
    testImplementation(libs.conscrypt.openjdk)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
