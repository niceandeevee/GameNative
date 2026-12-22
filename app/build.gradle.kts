plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.dagger.hilt)
    alias(libs.plugins.jetbrains.serialization)
    alias(libs.plugins.kotlinter)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

room {
    schemaDirectory("$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Debug-only: package the repo's manifest.json so debug builds read it locally (never in release).
abstract class CopyDebugManifest : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        manifest.get().asFile.copyTo(outputDir.file("manifest.json").get().asFile, overwrite = true)
    }
}

val copyDebugManifest = tasks.register<CopyDebugManifest>("copyDebugManifest") {
    manifest.set(rootProject.layout.projectDirectory.file("manifest.json"))
}

val DEFAULT_VERSION_CODE = 24

android {
    namespace = "app.gamenative"
    // Libraries built against API 37.2 (libarchive, androidx) refuse an older compileSdk (checkAarMetadata).
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    // https://developer.android.com/ndk/downloads
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "app.gamenative"

        minSdk = 26

        manifestPlaceholders["screenOrientation"] = "unspecified"

        // CI builds override this with -PversionCodeOverride (see androidComponents below)
        versionCode = DEFAULT_VERSION_CODE
        versionName = "1.4.0"

        val iconValue = "@mipmap/ic_launcher"
        val iconRoundValue = "@mipmap/ic_launcher_round"
        manifestPlaceholders.putAll(
            mapOf(
                "icon" to iconValue,
                "roundIcon" to iconRoundValue,
            ),
        )

        // Localization support - specify which languages to include

        vectorDrawables {
            useSupportLibrary = true
        }

        proguardFiles(
            // Optimizing R8 (inlining, class merging, dead-branch removal). What it could break without
            // anything in bytecode showing it (JNI, reflection) is pinned in proguard-rules.pro.
            getDefaultProguardFile("proguard-android-optimize.txt"),
            "proguard-rules.pro",
        )
    }

    flavorDimensions += "androidApi"
    productFlavors {
        create("modern") {
            dimension = "androidApi"
            minSdk = 29
            targetSdk = 36
            ndk.abiFilters += listOf("arm64-v8a")
            buildConfigField("String", "PRELOAD_BIONIC_SO", "\"libredirect-bionic-wx.so\"")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Release builds ran lintVital (~2.5 min) in parallel with R8 on the CI runner's 4 cores. It
    // only reports problems and never changes the APK; the PR checks compile and test every change.
    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // English only: also drops the translations bundled with libraries such as AppCompat.
    androidResources {
        localeFilters += listOf("en")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/DebugProbesKt.bin"
            excludes += "/junit/runner/smalllogo.gif"
            excludes += "/junit/runner/logo.gif"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
        jniLibs {
            // Native libs must be extracted to nativeLibraryDir: several are exec'd or LD_PRELOADed
            useLegacyPackaging = true
        }
        dex {
            // Store the dex uncompressed: ART reads it in place instead of unpacking it at install and
            // on every recompile. The APK is larger; speed comes first.
            useLegacyPackaging = false
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // CI passes -PtestForks=2 -PtestHeap=3g to split the suite over two test JVMs
                it.maxParallelForks = (project.findProperty("testForks") as String?)?.toIntOrNull() ?: 1
                it.maxHeapSize = (project.findProperty("testHeap") as String?) ?: "4g"
                it.testLogging {
                    events("failed")
                    // Print the assertion message in the CI log (the HTML report is not uploaded).
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
                // The mocking agent appends to the boot classpath, which disables CDS with a warning anyway.
                it.jvmArgs("-Xshare:off")
                // Robolectric fetches its android-all jars itself at test time (Maven Central by default)
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
    }

    // Configure Assets to be used in different variants
    sourceSets {
        getByName("modern") {
            assets {
                directories += listOf("src/modern/assets", "src/main/assets")
            }
        }
    }

    kotlinter {
        ignoreFormatFailures  = false
    }
}

dependencies {
    // a logging provider for the SLF4J API that JavaSteam pulls in (else: "No SLF4J providers were found" on start)
    runtimeOnly("org.slf4j:slf4j-nop:2.0.20")
    implementation(libs.material)

    // Chrome Custom Tabs (Nexus / account sign-in)
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.documentfile:documentfile:1.1.0")

    // JavaSteam
    val localBuild = false // Change to 'true' needed when building JavaSteam manually
    if (localBuild) {
        implementation(files("../../JavaSteam/build/libs/javasteam-1.8.0.1-26-SNAPSHOT.jar"))
        implementation(files("../../JavaSteam/javasteam-depotdownloader/build/libs/javasteam-depotdownloader-1.8.0.1-26-SNAPSHOT.jar"))
        implementation(libs.bundles.javasteam.dev)
    } else {
        implementation(libs.javasteam) {
            isChanging = version?.contains("SNAPSHOT") ?: false
        }
        // Steam Workshop item downloads (game installs use the Rust downloader).
        implementation(libs.javasteam.depotdownloader) {
            isChanging = version?.contains("SNAPSHOT") ?: false
        }
    }
    // Security provider JavaSteam loads by name (CryptoHelper) to decrypt depot manifests in Workshop downloads.
    implementation(libs.spongycastle)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.wireguard.tunnel)


    // Winlator
    implementation(libs.bundles.winlator)
    implementation(libs.libarchive.android)
    implementation(libs.zstd.jni) { artifact { type = "aar" } }
    implementation(libs.xz)
    implementation(libs.jzlib)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)
    implementation(libs.landscapist.coil)
    debugImplementation(libs.androidx.ui.tooling)

    // Support
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.apng)
    implementation(libs.datastore.preferences)
    implementation(libs.jetbrains.kotlinx.json)
    implementation(libs.kotlin.coroutines)
    implementation(libs.timber)
    implementation(libs.zxing)

    // Google Protobufs (JavaSteam's messages extend them)
    implementation(libs.protobuf.java)

    // Hilt
    implementation(libs.bundles.hilt)

    // KSP (Hilt, Room)
    ksp(libs.bundles.ksp)

    // Room Database
    implementation(libs.bundles.room)

    // Testing
    debugImplementation(libs.androidx.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.mockk)
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.zstd.jni)
    testImplementation(libs.orgJson)
    testImplementation(libs.mockwebserver)

    implementation("com.auth0.android:jwtdecode:2.1.0")

    // Samsung Performance SDK
    implementation(files("src/main/lib/perfsdk-v1.0.0.jar"))
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

// CI builds pass -PversionCodeOverride so every build is a higher version than the last one and
// installs over it as a normal update. Wired lazily rather than read at configuration time: the run
// number changes on every build and would otherwise invalidate the configuration cache each time.
androidComponents {
    onVariants { variant ->
        // AGP 9 no longer takes task outputs in the source-set DSL; add the debug manifest through the Variant API.
        if (variant.buildType == "debug") {
            variant.sources.assets?.addGeneratedSourceDirectory(copyDebugManifest, CopyDebugManifest::outputDir)
        }
        val versionCodeOverride = providers.gradleProperty("versionCodeOverride").map { it.toInt() }
        variant.outputs.forEach { it.versionCode.set(versionCodeOverride.orElse(DEFAULT_VERSION_CODE)) }
    }
}

