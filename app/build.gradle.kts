import java.util.Properties

val testAdMobAppId = "ca-app-pub-3940256099942544~3347511713"
val testInterstitialAdUnitId = "ca-app-pub-3940256099942544/1033173712"

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signingPropertiesFile = rootProject.file(".signing/keystore.properties")
val signingProperties = Properties().apply {
    if (signingPropertiesFile.exists()) signingPropertiesFile.inputStream().use(::load)
}
val adMobAppId = providers.gradleProperty("ALADIN_ADMOB_APP_ID").orNull
val interstitialAdUnitId = providers.gradleProperty("ALADIN_INTERSTITIAL_AD_UNIT_ID").orNull
val monetizationValues = listOf(adMobAppId, interstitialAdUnitId)
val monetizationConfigured = adMobAppId?.matches(Regex("^ca-app-pub-\\d{16}~\\d{10}$")) == true &&
    interstitialAdUnitId?.matches(Regex("^ca-app-pub-\\d{16}/\\d{10}$")) == true
require(monetizationValues.all { it == null } || monetizationConfigured) {
    "AdMob app and interstitial IDs must both be valid or both be absent."
}
val distributionChannel = providers.gradleProperty("distributionChannel").orElse("play").get()
require(distributionChannel in listOf("play", "github")) {
    "distributionChannel must be play or github."
}
gradle.taskGraph.whenReady {
    require(distributionChannel == "play" || allTasks.none {
        it.path == ":app:packageReleaseBundle" || it.path == ":app:packageDebugBundle"
    }) { "App bundles must use distributionChannel=play." }
}

android {
    ndkVersion = "28.2.13676358"
    namespace = "cz.majkey.pocasicesko"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.majkeylab.weatheraladin"
        minSdk = 29
        targetSdk = 36
        versionCode = 103
        versionName = "0.7.57"

        manifestPlaceholders["adMobAppId"] = adMobAppId ?: testAdMobAppId
        buildConfigField("boolean", "MONETIZATION_CONFIGURED", "false")
        buildConfigField("boolean", "PAYMENTS_ENABLED", "false")
        buildConfigField("String", "DISTRIBUTION_CHANNEL", "\"$distributionChannel\"")
        buildConfigField(
            "String", "EXTERNAL_DONATION_URL",
            "\"${if (distributionChannel == "github") "https://www.buymeacoffee.com/majkey" else ""}\"",
        )
        buildConfigField(
            "String",
            "INTERSTITIAL_AD_UNIT_ID",
            "\"${interstitialAdUnitId ?: testInterstitialAdUnitId}\"",
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["adMobAppId"] = testAdMobAppId
            buildConfigField("String", "INTERSTITIAL_AD_UNIT_ID", "\"$testInterstitialAdUnitId\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Google Play sends each device only its own libraries. The GitHub APK holds them all,
            // so it leaves out the x86 copies that emulators use.
            if (distributionChannel == "github") ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Match res/xml/locales_config.xml. Libraries bring about 80 languages the app cannot show.
        localeFilters += listOf("en", "cs", "de", "es", "fr")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (signingPropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes.named("release") {
        signingConfig = signingConfigs.findByName("release")
    }

    bundle {
        language {
            enableSplit = false
        }
    }
}

kotlin {
    jvmToolchain(17)
}

// R8 removes all path-iterator callers; keep the native bridge available in debug builds.
configurations.matching { it.name == "releaseRuntimeClasspath" }.configureEach {
    exclude(group = "androidx.graphics", module = "graphics-path")
}

val bloodJni = layout.buildDirectory.dir("generated/blood/jniLibs")
val ndkHome = androidComponents.sdkComponents.ndkDirectory
val buildBlood = tasks.register<Exec>("buildBlood") {
    val script = rootProject.file("tools/build-blood.py")
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    inputs.file(script)
    inputs.files(rootProject.fileTree("blood") { include("*.blood", "*.c", "*.h") })
    inputs.property("ndkVersion", android.ndkVersion)
    outputs.dir(bloodJni)
    commandLine(python, script, "radar", ndkHome.get(), bloodJni.get())
}
android.sourceSets.getByName("main").jniLibs.directories.add(bloodJni.get().asFile.absolutePath)
tasks.named("preBuild") { dependsOn(buildBlood) }

dependencies {
    implementation("com.google.android.play:age-signals:0.0.6")
    implementation("org.maplibre.gl:android-sdk-opengl:13.7.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.webkit:webkit:1.18.0")
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.shredzone.commons:commons-suncalc:3.11")
    compileOnly("com.android.billingclient:billing-ktx:9.1.0")
    compileOnly("com.google.android.gms:play-services-ads:25.4.0")
    compileOnly("com.google.android.ump:user-messaging-platform:4.0.0")
    debugImplementation("com.android.billingclient:billing-ktx:9.1.0")
    debugImplementation("com.google.android.gms:play-services-ads:25.4.0")
    debugImplementation("com.google.android.ump:user-messaging-platform:4.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
