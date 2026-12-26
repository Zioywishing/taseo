import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

fun resolveSigningValue(envKey: String, propKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

val releaseStoreFilePath = resolveSigningValue("TASEO_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = resolveSigningValue("TASEO_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = resolveSigningValue("TASEO_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = resolveSigningValue("TASEO_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning =
    !releaseStoreFilePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.miaospring.taseo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.miaospring.taseo"
        if (providers.gradleProperty("accessLab").isPresent) {
            testInstrumentationRunner = "com.miaospring.taseo.AccessProbe"
        }
        if (providers.gradleProperty("migrationLab").isPresent) {
            testInstrumentationRunner = "com.miaospring.taseo.MigrationProbe"
        }
        minSdk = 26
        targetSdk = 34
        versionCode = System.getenv("TASEO_VERSION_CODE")?.toIntOrNull() ?: 10
        versionName = System.getenv("TASEO_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "0.5.2"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val resolvedFile = file(releaseStoreFilePath!!)
                storeFile = resolvedFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                if (resolvedFile.extension.equals("p12", ignoreCase = true) ||
                    resolvedFile.extension.equals("pfx", ignoreCase = true)
                ) {
                    storeType = "PKCS12"
                }
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("migrationLab").isPresent) applicationIdSuffix = ".migrationlab"
            if (providers.gradleProperty("accessLab").isPresent) applicationIdSuffix = ".accesslab"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                null
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}

val verifyPluginI18n by tasks.registering {
    val pluginDir = rootProject.file("../plugin")
    inputs.files(
        fileTree(pluginDir) {
            include("server/**/*.ts", "shared/**/*.ts", "index.server.ts", "client/locales/*.ts")
        }
    )
    doLast {
        // 1. Enforce zero hardcoded CJK / Chinese punctuation leaks in plugin server & shared files
        val cjkRegex = Regex("[\\u4E00-\\u9FFF\\u3001-\\u3002\\uFF0C\\uFF1B\\uFF1A\\uFF08\\uFF09\\u300C\\u300D\\u3010\\u3011]")
        val leakFiles = fileTree(pluginDir) {
            include("server/**/*.ts", "shared/**/*.ts", "index.server.ts")
        }
        val leaks = mutableListOf<String>()
        leakFiles.forEach { file ->
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && cjkRegex.containsMatchIn(line)) {
                    leaks.add("${file.relativeTo(pluginDir)}:${idx + 1}: ${trimmed.take(120)}")
                }
            }
        }
        if (leaks.isNotEmpty()) {
            throw GradleException("Plugin server/shared i18n CJK leak detected:\n" + leaks.joinToString("\n"))
        }

        // 2. Enforce 9-locale key & {{placeholder}} parity against en.ts
        val localesDir = File(pluginDir, "client/locales")
        val kvRegex = Regex("""^\s*([a-zA-Z0-9_]+):\s*"((?:[^"\\]|\\.)*)",?\s*$""")
        val phRegex = Regex("""\{\{([a-zA-Z0-9_]+)\}\}""")
        fun parseLocale(f: File): Map<String, Set<String>> {
            val map = linkedMapOf<String, Set<String>>()
            var section = ""
            val secRegex = Regex("""^\s*([a-zA-Z0-9_]+):\s*\{\s*$""")
            f.readLines().forEach { line ->
                secRegex.matchEntire(line)?.let { m ->
                    val name = m.groupValues[1]
                    if (name != "en") section = name
                }
                kvRegex.matchEntire(line)?.let { m ->
                    val key = if (section.isNotEmpty()) "$section.${m.groupValues[1]}" else m.groupValues[1]
                    val phs = phRegex.findAll(m.groupValues[2]).map { it.groupValues[1] }.toSet()
                    map[key] = phs
                }
            }
            return map
        }
        val enMap = parseLocale(File(localesDir, "en.ts"))
        val localeFiles = localesDir.listFiles { f -> f.name.endsWith(".ts") && f.name != "index.ts" }
            ?.sortedBy { it.name } ?: emptyList()
        if (localeFiles.size != 9) {
            throw GradleException("Expected 9 plugin locale files, found ${localeFiles.size}")
        }
        for (lf in localeFiles) {
            val cur = parseLocale(lf)
            val missing = enMap.keys - cur.keys
            val extra = cur.keys - enMap.keys
            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                throw GradleException("Locale ${lf.name} key mismatch: missing=$missing, extra=$extra")
            }
            for ((k, expectedPhs) in enMap) {
                val actualPhs = cur[k] ?: emptySet()
                if (actualPhs != expectedPhs) {
                    throw GradleException("Locale ${lf.name} placeholder mismatch at $k: expected=$expectedPhs, got=$actualPhs")
                }
            }
        }
    }
}

val syncTaseoPlugin by tasks.registering(Sync::class) {
    dependsOn(verifyPluginI18n)
    from(rootProject.file("../plugin")) {
        include(
            "paseo-plugin.json",
            "package.json",
            "tsconfig.json",
            "OVERVIEW.md",
            "index.client.tsx",
            "index.server.ts",
            "client/**",
            "server/**",
            "shared/**"
        )
    }
    into(layout.projectDirectory.dir("src/main/assets/plugin"))
}

tasks.named("preBuild") {
    dependsOn(syncTaseoPlugin)
}
