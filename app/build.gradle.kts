// Wakelu app module. No third-party libraries: only the Android SDK and the Kotlin standard library.
//
// Flavors
//   standard  the full app. Wakelu Link (the optional agent bridge) is compiled in but stays "Not available"
//             unless a Link credentials asset is supplied at build time (see README "Wakelu Link").
//   offline   Link's network layer taken out entirely (no INTERNET permission). Build it from a staged tree:
//             python3 tools/play_flavor.py stage . <out-dir>/wakelu && cd <out-dir>/wakelu && ./gradlew assembleOfflineRelease
//
// Optional inputs (env var or -P property)
//   WAKELU_LINK_ASSETS / -Pwakelu.linkAssets   dir holding dbl/c.bin from tools/gen_link_creds.py
//   WAKELU_KEYSTORE, WAKELU_KEYSTORE_PASSWORD, WAKELU_KEY_ALIAS, WAKELU_KEY_PASSWORD   release signing
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun opt(env: String, prop: String): String? =
    (providers.environmentVariable(env).orNull ?: providers.gradleProperty(prop).orNull)?.takeIf { it.isNotBlank() }

// The source manifest keeps package + version (the plain aapt2 checks in tools/ read them there). AGP wants both in
// the DSL instead, so it gets a copy without them.
val srcManifest = file("src/main/AndroidManifest.xml")
val manifestText = srcManifest.readText()
fun manifestAttr(name: String): String =
    Regex("""android:$name="([^"]+)"""").find(manifestText)?.groupValues?.get(1) ?: error("no android:$name in $srcManifest")
val genManifest = layout.buildDirectory.file("gen-manifest/AndroidManifest.xml").get().asFile
genManifest.parentFile.mkdirs()
genManifest.writeText(
    manifestText
        .replace(Regex("""\s+package="[^"]+""""), "")
        .replace(Regex("""\s+android:versionCode="[^"]+""""), "")
        .replace(Regex("""\s+android:versionName="[^"]+""""), "")
)

val linkAssets = opt("WAKELU_LINK_ASSETS", "wakelu.linkAssets")?.let { file(it) }
if (linkAssets != null) require(file("$linkAssets/dbl/c.bin").isFile) { "$linkAssets/dbl/c.bin not found" }
val staged = rootProject.file("PLAY_STAGE.txt").isFile
val ks = opt("WAKELU_KEYSTORE", "wakelu.keystore")

android {
    namespace = "com.lulabs.wakelu"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "com.lulabs.wakelu"
        minSdk = 31
        targetSdk = 36
        versionCode = manifestAttr("versionCode").toInt()
        versionName = manifestAttr("versionName")
    }

    // No Google-encrypted dependency metadata in the APK/AAB signing block (F-Droid/IzzyOnDroid ask for this).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    sourceSets["main"].apply {
        manifest.srcFile(genManifest)
        java.srcDirs("src/main/java")
        res.srcDirs("src/main/res")
        assets.srcDirs(listOfNotNull("src/main/assets", linkAssets?.path))
    }

    flavorDimensions += "link"
    productFlavors {
        create("standard") { dimension = "link" }
        create("offline") { dimension = "link" }
    }
    sourceSets["offline"].res.srcDirs("src/play/res")

    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = opt("WAKELU_KEYSTORE_PASSWORD", "wakelu.keystorePassword")
            keyAlias = opt("WAKELU_KEY_ALIAS", "wakelu.keyAlias")
            keyPassword = opt("WAKELU_KEY_PASSWORD", "wakelu.keyPassword") ?: storePassword
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (ks != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "META-INF/*.kotlin_module" }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// The offline flavor only makes sense from a tree staged by tools/play_flavor.py (Link code removed).
gradle.taskGraph.whenReady {
    if (!staged && allTasks.any { it.path.startsWith(":app:") && it.name.contains("Offline") && it.name.startsWith("assemble") })
        throw GradleException("The offline flavor builds from a staged tree: python3 tools/play_flavor.py stage . <out-dir>/wakelu")
}
