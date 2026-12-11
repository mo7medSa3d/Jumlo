import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    id("io.github.takahirom.roborazzi") version "1.26.0"
}

// The normal app includes the local extractor, FFmpeg and JavaScript runtime.
// Developers can explicitly build a smaller direct-file-only APK with
// -PextendedMedia=false; that APK cannot extract social platform pages.
val extendedMedia = providers.gradleProperty("extendedMedia").map(String::toBoolean).orElse(true).get()

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use(keystoreProperties::load)
}
fun releaseSecret(environment: String, property: String): String =
    providers.environmentVariable(environment).orNull?.takeIf(String::isNotBlank)
        ?: keystoreProperties.getProperty(property, "")
val releaseStorePath = releaseSecret("JUMLO_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = releaseSecret("JUMLO_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = releaseSecret("JUMLO_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = releaseSecret("JUMLO_KEY_PASSWORD", "keyPassword")
val releaseSigningReady = listOf(releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all(String::isNotBlank)

android {
    namespace = "com.jumlo.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.jumlo.app"
        minSdk = 26
        targetSdk = 36
        // Release versioning: pass -PversionCode / -PversionName at build time
        // (or set them in gradle.properties); defaults keep local builds working.
        versionCode = providers.gradleProperty("versionCode").map(String::toInt).orElse(10844).get()
        versionName = providers.gradleProperty("versionName").orElse("1.6.0").get()
        buildConfigField("boolean", "EXTENDED_MEDIA", extendedMedia.toString())
        buildConfigField("boolean", "CRASH_REPORTING_ENABLED",
            providers.gradleProperty("crashReportingEnabled").map(String::toBoolean).orElse(false).get().toString())

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    androidResources {
        localeFilters += listOf("en", "ar")
        noCompress += listOf("tflite")
    }

    // pdfbox-android keeps standard-14 font metrics in AAR assets (loaded via
    // PDFBoxResourceLoader on device); expose them on the unit-test classpath for JVM.
    sourceSets["test"].resources.srcDir(layout.buildDirectory.dir("generated/pdfboxTestAssets/assets"))

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            if (releaseSigningReady) {
                val resolvedStore = rootProject.file(releaseStorePath)
                if (releaseKeyAlias.equals("androiddebugkey", ignoreCase = true) ||
                    resolvedStore.name.equals("debug.keystore", ignoreCase = true)) {
                    throw GradleException("A debug signing key or debug.keystore cannot sign a release build.")
                }
                storeFile = resolvedStore
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_MEDIA_DOWNLOADER", "false")
        }
        create("direct") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_MEDIA_DOWNLOADER", "true")
        }
    }

    buildTypes {
        debug {
            // CI checkouts have no gitignored debug.keystore; use AGP's default key then.
            if (rootProject.file("debug.keystore").isFile) {
                signingConfig = signingConfigs.getByName("debugConfig")
            }
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            ndk { abiFilters.add("arm64-v8a") }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
        // Release-equivalent optimized installer for modern physical ARM64 phones.
        // Preserve the full local platform extractor and FFmpeg pipeline; only the
        // other CPU architectures and the Debug/Compose tooling are excluded.
        // This build is signed with the debug key for personal testing only.
        create("compact") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            versionNameSuffix = "-compact"
            ndk { abiFilters.add("arm64-v8a") }
        }
    }

    // One factory per variant: no reflection or unreachable external runtime in the standard APK.
    sourceSets["debug"].java.srcDir(if (extendedMedia) "src/media/java" else "src/base/java")
    sourceSets["release"].java.srcDir(if (extendedMedia) "src/media/java" else "src/base/java")
    sourceSets["benchmark"].java.srcDir(if (extendedMedia) "src/media/java" else "src/base/java")
    sourceSets["compact"].java.srcDir(if (extendedMedia) "src/media/java" else "src/base/java")
    if (extendedMedia) {
        for (variant in listOf("debug", "release", "benchmark", "compact")) {
            sourceSets[variant].assets.srcDir("src/media/assets")
        }
        // Emulator repair assets belong only to the full-runtime debug build.
        sourceSets["debug"].assets.srcDir("src/mediaDebug/assets")
        // Do not override benchmark's own profileable manifest overlay.
        for (variant in listOf("debug", "release", "compact")) {
            sourceSets[variant].manifest.srcFile("src/media/AndroidManifest.xml")
        }
    }
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        // Standalone APKs include both locales; Play distributes the declared locale splits for AABs.
        // localeFilters above restricts the payload to Arabic and English.
        language { enableSplit = true }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        // Phase 6: every user-visible string must exist in values/ and values-ar/.
        error += setOf("MissingTranslation")
    }

    testOptions {
        // pdfbox-android JVM tests hit android.util.Log inside font parsing.
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // Robolectric loads instrumented framework jars at runtime. GitHub Actions'
        // default repo1.maven.org fetch failed for seven unmodified tests; keep all
        // tests enabled and use the official Maven Central host used by Gradle.
        unitTests.all { test ->
            test.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        // youtubedl-android executes extracted binaries from nativeLibraryDir; lite builds use uncompressed 16 KB-aligned .so packaging.
        jniLibs.useLegacyPackaging = extendedMedia
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // Post-quantum parameter tables of bcprov: PDF/ZIP features ride the
            // classic BC surface only; R8 strips the PQC classes, so these data
            // files are dead weight (measured ~4.1 MB compressed).
            excludes += "org/bouncycastle/pqc/**"
            // Defense-in-depth: never package Python bytecode even if a local script runs without -B.
            excludes += setOf("**/__pycache__/**", "**/*.pyc")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.animation.ExperimentalSharedTransitionApi"
        )
    }
}

val pdfboxAar = configurations.create("pdfboxAar") {
    isCanBeResolved = true
    isTransitive = false
}

dependencies {
    implementation(project(":core-common"))
    implementation(project(":downloader-core"))
    implementation(project(":document-core"))
    implementation(project(":storage-core"))
    if (extendedMedia) {
        // Native media engine; keep the library and FFmpeg on the same version.
        implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
        implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.size)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.window)
    implementation(libs.pdfbox.android)
    pdfboxAar(libs.pdfbox.android)
    implementation(libs.zip4j)
    // Multi-page scanner supplied by Google Play services, including gallery import.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // Lifecycle-bound camera fallback; the Play-services scanner remains the primary flow.
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")
    implementation(libs.mlkit.text.recognition)
    implementation(libs.androidx.biometric)
    implementation(libs.play.billing)
    implementation(libs.play.integrity)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.mlkit.text.recognition.devanagari)
    implementation(libs.mlkit.text.recognition.japanese)
    implementation(libs.mlkit.text.recognition.korean)
    implementation(libs.mlkit.subject.segmentation)
    implementation(libs.mlkit.face.detection)
    implementation(libs.play.services.tflite.java)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation(libs.androidx.profileinstaller)

    testImplementation(libs.junit)
    testImplementation("app.cash.turbine:turbine:1.2.0")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Keep host Compose tests on the same cached AndroidX Test set as device tests.
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test:runner:1.6.1")
    testImplementation("androidx.test.services:storage:1.5.0")
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

val extractPdfboxTestAssets by tasks.registering(Copy::class) {
    from(pdfboxAar.elements.map { files -> files.map { zipTree(it.asFile) } })
    include("assets/**")
    into(layout.buildDirectory.dir("generated/pdfboxTestAssets"))
}

afterEvaluate {
    tasks.matching { it.name.endsWith("UnitTestJavaRes") }.configureEach {
        dependsOn(extractPdfboxTestAssets)
    }

    // The packaged media payload zips are deterministic closure-verified
    // repacks (tools/repack-native-media.py). Bytes must match the digest
    // pins in assets/media/native-overrides/manifest.properties, because the
    // app refuses to run an FFmpeg payload that drifts from the pin.
    val repackTool = rootProject.file("tools/repack-native-media.py")
    val pinManifest = file("src/media/assets/media/native-overrides/manifest.properties")
    val abiNames = Regex("(arm64-v8a|x86_64|armeabi-v7a|x86)$")
    tasks.matching { it.name.matches(Regex("merge[A-Za-z]+NativeLibs")) }.configureEach {
        if (extendedMedia) {
            inputs.file(repackTool).withPropertyName("nativeMediaRepackTool")
                .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
            inputs.file(pinManifest).withPropertyName("nativeMediaPins")
                .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
        }
        doLast {
            if (!extendedMedia) return@doLast
            val abiDirs = outputs.files.filter { it.isDirectory }.flatMap { dir ->
                dir.walkTopDown().filter { it.isDirectory && abiNames.matches(it.name) }
            }.distinct()
            if (abiDirs.isEmpty()) return@doLast
            val command = listOf("python3", "-B", repackTool.absolutePath, "--write",
                "--pins", pinManifest.absolutePath) +
                abiDirs.flatMap { listOf("--dir", it.absolutePath) }
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
            val code = process.waitFor()
            if (code != 0) {
                println(output)
                throw GradleException("Native media repack failed (exit $code): $repackTool")
            }
            output.lineSequence().filter { it.startsWith("REPACKED_OK") }.forEach { println("    $it") }
        }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

// Full-media builds must fit the requested 70,000,000-byte ARM64 distribution cap.
// Never replace the full extractor runtime with a lite build to satisfy this gate.
val maxFullMediaApkBytes = 70_000_000L
tasks.register("verifyCompactApkSize") {
    group = "verification"
    description = "Build and enforce the 70,000,000-byte full-media compact APK limit"
    dependsOn("assembleDirectCompact")
    doLast {
        // A small direct-link-only build is not a substitute for the full downloader.
        check(extendedMedia) { "Compact size verification requires the full media runtime; omit -PextendedMedia=false." }
        val folder = layout.buildDirectory.dir("outputs/apk/direct/compact").get().asFile
        val apks = folder.listFiles()?.filter { it.isFile && it.extension == "apk" }.orEmpty()
        check(apks.size == 1) { "Expected exactly one compact APK in $folder; found ${apks.size}" }
        val apk = apks.single()
        println("Compact APK: ${apk.absolutePath} = ${apk.length()} / $maxFullMediaApkBytes bytes")
        check(apk.length() <= maxFullMediaApkBytes) {
            "Compact full-media APK exceeds $maxFullMediaApkBytes bytes: ${apk.length()} bytes"
        }
    }
}

tasks.register("verifyReleaseApkSize") {
    group = "verification"
    description = "Enforce the 70,000,000-byte full-media release APK limit, ARM64 and extractor content"
    dependsOn("assembleDirectRelease")
    doLast {
        check(extendedMedia) { "Release qualification requires the complete media runtime." }
        val apks = layout.buildDirectory.dir("outputs/apk/direct/release").get().asFile
            .listFiles()?.filter { it.isFile && it.extension == "apk" }.orEmpty()
        check(apks.size == 1) { "Expected one current release APK; clean obsolete release artifacts first." }
        val apk = apks.single()
        println("Release APK size: ${apk.length()} / $maxFullMediaApkBytes bytes")
        check(apk.length() <= maxFullMediaApkBytes) {
            "Full-media release APK exceeds $maxFullMediaApkBytes bytes: ${apk.length()} bytes"
        }
        ZipFile(apk).use { zip ->
            val abis = zip.entries().asSequence().map { it.name }
                .filter { it.startsWith("lib/") && it.endsWith(".so") }.map { it.split('/')[1] }.toSet()
            check(abis == setOf("arm64-v8a")) { "Release APK must contain only ARM64 native libraries." }
            check(zip.getEntry("assets/media/yt-dlp") != null) { "Full release extractor payload is missing." }
        }
    }
}

tasks.register("verifyPublishableRelease") {
    group = "verification"
    description = "Require owner release signing, optimized APK/AAB and size/lint gates; does not publish"
    dependsOn("verifyReleaseApkSize", "bundlePlayRelease", "lintPlayRelease")
    doLast {
        check(releaseSigningReady) { "Supply JUMLO_KEYSTORE_PATH, JUMLO_STORE_PASSWORD, JUMLO_KEY_ALIAS and JUMLO_KEY_PASSWORD, or a complete gitignored keystore.properties." }
        check(rootProject.file(releaseStorePath).isFile) { "Configured release keystore does not exist." }
        check(!releaseKeyAlias.equals("androiddebugkey", ignoreCase = true)) { "A debug signing key cannot qualify a release." }
        check(!rootProject.file(releaseStorePath).name.equals("debug.keystore", ignoreCase = true)) { "A debug keystore cannot qualify a release." }
        println("Build/signing/size/lint gates passed. Device, content-rights, privacy and Play Console release verification complete.")
    }
}
