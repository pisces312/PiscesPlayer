import javax.inject.Inject
import com.android.build.api.variant.FilterConfiguration
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.HexFormat
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.dagger.hilt.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.baselineprofile)
    id("kotlin-parcelize")
}

abstract class FetchSherpaRuntime : DefaultTask() {
    @get:Input abstract val offline: Property<Boolean>
    @get:Input abstract val release: Property<String>
    @get:OutputFile abstract val archive: RegularFileProperty

    @TaskAction
    fun fetch() {
        val output = archive.get().asFile
        fun matches(file: File): Boolean = file.isFile &&
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.readBytes())) ==
            "03f9c4df965f21c71269365a7951a7f23b5696fddd093fa318c80d65550ab780"
        if (matches(output)) return
        if (offline.get()) throw GradleException("Sherpa-ONNX runtime is missing from the Gradle cache")
        output.parentFile.mkdirs()
        val temporary = File.createTempFile("sherpa-", ".part", output.parentFile)
        try {
            val connection = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v${release.get()}/${output.name}")
                .toURL().openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                }
            connection.getInputStream().use { input -> temporary.outputStream().use { input.copyTo(it) } }
            check(matches(temporary)) { "Unexpected Sherpa-ONNX runtime checksum" }
            temporary.copyTo(output, overwrite = true)
        } finally {
            temporary.delete()
        }
    }
}

val sherpaVersion = "1.13.4"
val sherpaRuntime = tasks.register<FetchSherpaRuntime>("fetchSherpaRuntime") {
    offline.set(gradle.startParameter.isOffline)
    release.set(sherpaVersion)
    archive.set(rootProject.layout.projectDirectory.file(".gradle/voice/sherpa-onnx-$sherpaVersion.aar"))
}

abstract class PrepareSherpaRuntime : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val upstream: RegularFileProperty
    @get:Input abstract val onnxRuntimeVersion: Property<String>
    @get:OutputFile abstract val archive: RegularFileProperty

    @TaskAction
    fun prepare() {
        check(onnxRuntimeVersion.get() == "1.28.0") {
            "Verify the Sherpa-ONNX JNI binding before changing ONNX Runtime"
        }
        val output = archive.get().asFile
        output.parentFile.mkdirs()
        ZipFile(upstream.get().asFile).use { source ->
            ZipOutputStream(output.outputStream().buffered()).use { target ->
                // The app uses Sherpa's Java API and supplies its ONNX Runtime dependency separately.
                source.entries().asSequence().filter { entry ->
                    !entry.name.startsWith("jni/") || entry.name.endsWith("/libsherpa-onnx-jni.so")
                }.forEach { entry ->
                    target.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                    source.getInputStream(entry).use { input ->
                        if (entry.name.startsWith("jni/")) {
                            target.write(bindSherpaToPlayerRuntime(entry.name, input.readBytes()))
                        } else {
                            input.copyTo(target)
                        }
                    }
                    target.closeEntry()
                }
            }
        }
    }

    private fun bindSherpaToPlayerRuntime(entryName: String, bytes: ByteArray): ByteArray {
        // Offsets of .gnu.version_r and .dynstr in the checksum-pinned Sherpa 1.13.4 AAR.
        val (versionNeeds, strings) = when (entryName.split('/')[1]) {
            "arm64-v8a" -> 0x220c to 0x2fc4
            "armeabi-v7a" -> 0x1784 to 0x2530
            "x86_64" -> 0x21d8 to 0x2f7c
            "x86" -> 0x17b8 to 0x257c
            else -> error("Unexpected Sherpa library: $entryName")
        }
        val elf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val oldVersion = "VERS_1.27.0\u0000"
        val newVersion = "VERS_1.28.0\u0000"
        val libraryName = "libonnxruntime.so\u0000".encodeToByteArray()
        val libraryOffset = strings + elf.getInt(versionNeeds + 4)
        val versionAux = versionNeeds + elf.getInt(versionNeeds + 8)
        val versionOffset = strings + elf.getInt(versionAux + 8)
        check(elf.getShort(versionNeeds).toInt() == 1 && elf.getShort(versionNeeds + 2).toInt() == 1 &&
            bytes.copyOfRange(libraryOffset, libraryOffset + libraryName.size).contentEquals(libraryName) &&
            bytes.copyOfRange(versionOffset, versionOffset + oldVersion.length).contentEquals(oldVersion.encodeToByteArray()) &&
            elf.getInt(versionAux) == elfVersionHash(oldVersion)
        ) { "Unexpected ONNX Runtime version requirement in $entryName" }

        // Sherpa imports only OrtGetApiBase. ORT 1.28.0 still supplies the API 27 table it requests.
        // The same-length version name and SysV hash are the only changes to the ELF.
        newVersion.encodeToByteArray().copyInto(bytes, versionOffset)
        elf.putInt(versionAux, elfVersionHash(newVersion))
        return bytes
    }

    private fun elfVersionHash(version: String): Int = version.trimEnd('\u0000').fold(0) { hash, character ->
        val bits = (hash shl 4) + character.code
        (bits xor ((bits and 0xf0000000.toInt()) ushr 24)) and 0x0fffffff
    }
}

val prepareSherpaRuntime = tasks.register<PrepareSherpaRuntime>("prepareSherpaRuntime") {
    upstream.set(sherpaRuntime.flatMap { it.archive })
    onnxRuntimeVersion.set(libs.versions.onnxRuntime)
    archive.set(layout.buildDirectory.file("voice/sherpa-onnx-$sherpaVersion.aar"))
}

/**
 * Copies a single file from the project directory into a generated assets directory.
 *
 * A plain [Copy] task cannot be wired with
 * `variant.sources.assets.addGeneratedSourceDirectory`, which requires the task to expose
 * its output as a [DirectoryProperty].
 */
abstract class CopyAssetFile : DefaultTask() {
    @get:InputFile
    abstract val sourceFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun copyFile() {
        fileSystemOperations.copy {
            from(sourceFile)
            into(outputDirectory)
        }
    }
}

/**
 * Writes the source revision into an asset that the About screen reads.
 *
 * Only facts about the checked-out commit go in here - never the clock, the branch name or a
 * `-dirty` marker. F-Droid's build server applies prebuild patches (leaving the tree dirty) and
 * builds in a different directory, so any of those would make two builds of the same commit
 * differ and break the reproducible-build comparison.
 *
 * The git calls happen in the task action, never during configuration: a value read at
 * configuration time is serialized into the configuration cache and would go stale on the next
 * build. `outputs.upToDateWhen { false }` is set at registration time so the asset is refreshed
 * on every build. Keeping this in assets (instead of BuildConfig or resValue) means a refreshed
 * asset only re-runs mergeAssets/packaging - Kotlin compilation and R8 stay UP-TO-DATE.
 */
abstract class GenerateBuildInfo : DefaultTask() {

    @get:Input
    abstract val gitExecutable: Property<String>

    @get:Input
    abstract val repositoryRoot: Property<String>

    @get:Input
    abstract val versionName: Property<String>

    /**
     * False for release builds: the APK then carries no git metadata at all, so its bytes are a
     * pure function of the source tree. See `vcsInfo.include = false` in the release build type
     * for the AGP-generated half of the same story.
     */
    @get:Input
    abstract val includeGitInfo: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    /** Returns null (instead of failing the build) when git is missing or the tree has no .git. */
    private fun git(vararg args: String): String? {
        val stdout = ByteArrayOutputStream()
        val result = try {
            execOperations.exec {
                commandLine(gitExecutable.get(), *args)
                workingDir(File(repositoryRoot.get()))
                standardOutput = stdout
                errorOutput = ByteArrayOutputStream()
                isIgnoreExitValue = true
            }
        } catch (_: Exception) {
            return null
        }
        return if (result.exitValue == 0) stdout.toString(Charsets.UTF_8.name()).trim() else null
    }

    @TaskAction
    fun generate() {
        val outputFile = outputDirectory.file("build-info.properties").get().asFile
        outputFile.parentFile.mkdirs()

        if (!includeGitInfo.get()) {
            outputFile.writeText("versionName=${versionName.get()}\n", Charsets.UTF_8)
            return
        }

        val commit = git("rev-parse", "--short=8", "HEAD") ?: "unknown"
        val commitFull = git("rev-parse", "HEAD") ?: "unknown"
        // Committer date, not author date: amend/rebase/cherry-pick move the committer date.
        val commitTimeEpochSec = git("log", "-1", "--format=%ct") ?: ""
        // No --dirty: the build server's prebuild patches leave the tree dirty, so a suffix
        // appended there but not here is enough to break byte-identical rebuilds.
        val describe = git("describe", "--tags", "--always") ?: commit

        outputFile.writeText(
            buildString {
                appendLine("commit=$commit")
                appendLine("commitFull=$commitFull")
                appendLine("commitTimeEpochSec=$commitTimeEpochSec")
                appendLine("describe=$describe")
                appendLine("versionName=${versionName.get()}")
            },
            Charsets.UTF_8,
        )
    }
}

/**
 * Repackages material-icons-extended so the APK only carries the icons the app references.
 *
 * Both variants now run R8, which would drop the ~10k unused icon classes anyway, but feeding
 * it the full extended AAR still costs compile and dex time on every build. This task scans the
 * Kotlin sources
 * for `Icons.<style>.<Name>` references, copies the matching classes (plus any `NameKt$...`
 * synthetics) out of the AAR's classes.jar, and emits them as a small jar that replaces the
 * original dependency. Icons that live in material-icons-core are simply not present in the
 * extended AAR and stay provided by that dependency. Adding a new icon needs no manual step: the
 * scan is an input of the task, so the next build picks it up.
 */
abstract class GenerateUsedIconJar : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val kotlinSources: ConfigurableFileCollection

    @get:InputFile
    abstract val iconsAar: RegularFileProperty

    @get:OutputFile
    abstract val outputJar: RegularFileProperty

    @TaskAction
    fun generate() {
        val iconPattern = Regex(
            """\bIcons\.(Filled|Outlined|Rounded|Sharp|TwoTone|Default|""" +
                """AutoMirrored\.(?:Filled|Outlined|Rounded|Sharp|TwoTone|Default))\.(\w+)"""
        )
        val usedClasses = mutableSetOf<String>()
        kotlinSources.files.filter { it.isFile }.forEach { source ->
            source.forEachLine { line ->
                iconPattern.findAll(line).forEach { match ->
                    val rawStyle = match.groupValues[1]
                    val name = match.groupValues[2]
                    val style = when {
                        rawStyle == "Default" -> "filled"
                        rawStyle.startsWith("AutoMirrored.") -> {
                            val mirrored = rawStyle.substringAfter("AutoMirrored.")
                            "automirrored/" + if (mirrored == "Default") "filled" else mirrored.lowercase()
                        }
                        else -> rawStyle.lowercase()
                    }
                    usedClasses += "androidx/compose/material/icons/$style/${name}Kt"
                }
            }
        }

        val aarFile = iconsAar.asFile.get()
        val classesJar = File(temporaryDir, "classes.jar")
        ZipFile(aarFile).use { aar ->
            val entry = aar.getEntry("classes.jar")
                ?: throw GradleException("$aarFile does not contain classes.jar")
            aar.getInputStream(entry).use { input ->
                classesJar.outputStream().use { output -> input.copyTo(output) }
            }
        }

        val destination = outputJar.asFile.get()
        destination.parentFile.mkdirs()
        var packedIcons = 0
        JarOutputStream(destination.outputStream()).use { jar ->
            ZipFile(classesJar).use { icons ->
                icons.entries().asSequence()
                    .filter { entry ->
                        // Keep the zip layout and META-INF as-is: without the .kotlin_module file
                        // the Kotlin compiler cannot resolve the package-level icon properties.
                        entry.isDirectory ||
                            entry.name.startsWith("META-INF/") ||
                            run {
                                val className = entry.name.removeSuffix(".class")
                                usedClasses.any { used ->
                                    className == used || className.startsWith("$used$")
                                }
                            }
                    }
                    .forEach { entry ->
                        jar.putNextEntry(JarEntry(entry.name))
                        if (!entry.isDirectory) {
                            icons.getInputStream(entry).use { input -> input.copyTo(jar) }
                            if (!entry.name.startsWith("META-INF/")) packedIcons++
                        }
                        jar.closeEntry()
                    }
            }
        }
        if (packedIcons == 0) throw GradleException("No icon classes were found in $aarFile")
        logger.info("Packed $packedIcons icon classes into $destination")
    }
}

// Release signing credentials come from the KEY_* environment variables, and from nowhere else.
// Refusing to read a keystore.properties file is the point: no
// plaintext password can be picked up off the working tree on any machine, this one or CI, and
// nothing here is an undeclared build input. providers.environmentVariable() is used instead of
// System.getenv() so the values stay configuration-cache inputs.
val signingValue: (String) -> String? = { envName ->
    providers.environmentVariable(envName).orNull?.takeIf { it.isNotBlank() }
}

// null when KEY_STORE_LOCATION is unset, which is what leaves `hasReleaseSigningConfig` false
// and yields an unsigned release APK instead of a failed build.
val releaseSigningStoreFile = signingValue("KEY_STORE_LOCATION")?.let { rootProject.file(it) }
val releaseSigningStorePassword = signingValue("KEY_STORE_PASSWORD")
val releaseSigningKeyAlias = signingValue("KEY_ALIAS")
val releaseSigningKeyPassword = signingValue("KEY_PASSWORD")
val disableReleaseSigning = providers.gradleProperty("pixelplayer.disableReleaseSigning")
    .getOrElse("false")
    .toBoolean()
val hasReleaseSigningConfig = !disableReleaseSigning &&
    releaseSigningStoreFile?.isFile == true &&
    releaseSigningStorePassword != null &&
    releaseSigningKeyAlias != null &&
    releaseSigningKeyPassword != null

val enableAbiSplits = providers.gradleProperty("pixelplayer.enableAbiSplits")
    .getOrElse("true")
    .toBoolean()

val publishArmSplits = providers.gradleProperty("pixelplayer.publishArmSplits")
    .getOrElse("false")
    .toBoolean()

val enableComposeCompilerReports = providers.gradleProperty("pixelplayer.enableComposeCompilerReports")
    .getOrElse("false")
    .toBoolean()

// Debug runs R8 in shrink-only mode (no obfuscation, no optimization) so stack traces stay
// readable without retrace. Set -Ppixelplayer.enableDebugMinify=false to get the historical
// fully unminified debug build - required for connectedDebugAndroidTest, whose test APK calls
// app members by their original names that R8 shrinking may have removed.
val enableDebugMinify = providers.gradleProperty("pixelplayer.enableDebugMinify")
    .getOrElse("true")
    .toBoolean()

// Resolves the full material-icons-extended AAR for GenerateUsedIconJar only. The app classpath
// gets the generated subset jar instead, so the unused ~10k icon classes never reach the debug
// dex (release already drops them via R8).
val iconsExtendedAar = configurations.create("iconsExtendedAar") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

// The extended artifact is multiplatform; request the Android AAR directly so the task always
// receives a zip containing classes.jar regardless of metadata handling.
dependencies {
    add(
        iconsExtendedAar.name,
        "androidx.compose.material:material-icons-extended-android:" +
            "${libs.versions.composeMaterialIcons.get()}@aar"
    )
}

val generateUsedIconJar = tasks.register<GenerateUsedIconJar>("generateUsedIconJar") {
    kotlinSources.from(fileTree("src") { include("**/*.kt") })
    iconsAar.set(layout.file(iconsExtendedAar.elements.map { it.single().asFile }))
    outputJar.set(layout.buildDirectory.file("generated/icons/material-icons-extended-used.jar"))
}

// The in-app changelog reads CHANGELOG.md at runtime, so the repository file is the single
// source of truth instead of a hardcoded list of localized entries.
val generatedChangelogAssets = layout.buildDirectory.dir("generated/assets/changelog")
val copyChangelog = tasks.register<CopyAssetFile>("copyChangelog") {
    sourceFile.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
    outputDirectory.set(generatedChangelogAssets)
}
val copyAppLicense = tasks.register<CopyAssetFile>("copyAppLicense") {
    sourceFile.set(rootProject.layout.projectDirectory.file("LICENSE"))
    outputDirectory.set(layout.buildDirectory.dir("generated/assets/app-license"))
}
val copyAppNotice = tasks.register<CopyAssetFile>("copyAppNotice") {
    sourceFile.set(rootProject.layout.projectDirectory.file("NOTICE"))
    outputDirectory.set(layout.buildDirectory.dir("generated/assets/app-notice"))
}

// generateBuildInfo is registered per variant inside androidComponents below: release builds
// emit only versionName (no git metadata — see vcsInfo.include in the release build type),
// debug builds emit the full commit facts for diagnostics.

@Suppress("DEPRECATION")
android {
    namespace = "com.pisces312.piscesplayer"
    compileSdk = 37
    sourceSets {
        getByName("androidTest") {
            assets.directories.add(file("$projectDir/schemas").path)
        }
    }

    androidResources {
        // Keep only the languages we actually ship. Without this the app picks up
        // every locale our AndroidX dependencies carry, which bloats the APK and
        // makes the system language picker offer languages we have no strings for.
        localeFilters.addAll(
            listOf(
                "en", "ar", "de", "es", "fr", "in",
                "it", "ko", "nb", "ru", "tr", "zh-rCN"
            )
        )
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "/META-INF/io.netty.versions.properties",
                "META-INF/CONTRIBUTORS.md",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE.md",
                // ~13 MB compressed / 33 MB raw. Downloaded on demand by
                // JapaneseDictionaryManager and loaded through ExternalDictionaryTokenizer.
                "com/atilika/kuromoji/ipadic/*.bin"
            )
            pickFirsts += listOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE.txt"
            )
        }
    }

    defaultConfig {
        applicationId = "com.pisces312.piscesplayer"
        minSdk = 29
        targetSdk = 37
        versionCode = (project.findProperty("APP_VERSION_CODE") as? String)?.toInt() ?: 1
        versionName = (project.findProperty("APP_VERSION_NAME") as? String) ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = checkNotNull(releaseSigningStoreFile)
                storePassword = checkNotNull(releaseSigningStorePassword)
                keyAlias = checkNotNull(releaseSigningKeyAlias)
                keyPassword = checkNotNull(releaseSigningKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            // Separate application id so debug and release can be installed side by side.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // R8 in shrink-only mode: proguard-debug.pro turns obfuscation and optimization
            // off, so class/method names and line numbers in stack traces stay verbatim while
            // unused code and resources are still dropped. The keep rules are the same ones
            // release uses - reflection-heavy libraries (Room, Hilt, Gson, ...) need them in
            // any shrunk variant. Instrumented tests do NOT run against this variant (the test
            // APK reaches for members R8 may delete); build with
            // -Ppixelplayer.enableDebugMinify=false when they are needed.
            isMinifyEnabled = enableDebugMinify
            isShrinkResources = enableDebugMinify
            if (enableDebugMinify) {
                // AGP 9 rejects proguard-android.txt; the optimize base file is fine because
                // proguard-debug.pro explicitly turns optimization (and obfuscation) back off.
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro",
                    "proguard-debug.pro"
                )
            }
        }

        release {
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Keep the git commit hash out of META-INF/version-control-info.textproto so the
            // release APK is a pure function of the source tree: a docs-only commit must not
            // change the bytes. Recommended by F-Droid's reproducible-builds documentation.
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        aidl = true
        compose = true
        buildConfig = true
    }

    // AGP writes an encrypted "Dependency metadata" block (ID 0x504B4453) into the APK Signing
    // Block by default. F-Droid's scanner rejects any APK carrying it, so keep it out of both
    // the APK and any App Bundle. It carries no runtime data; removing it does not change the app.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.useJUnitPlatform() }
    }

    lint {
        checkReleaseBuilds = false
    }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            if (enableAbiSplits) {
                include("arm64-v8a")
                if (publishArmSplits) include("armeabi-v7a")
                isUniversalApk = false
            }
        }
    }

    bundle {
        abi.enableSplit = true
        density.enableSplit = true
        language.enableSplit = true
    }

    // Reproducible builds: the F-Droid buildserver image has no NDK, so AGP cannot strip
    // native libs there ("Unable to strip ... packaging them as they are") while local
    // builds with an NDK do strip them. Keep debug symbols for every .so so the packaged
    // libs are identical regardless of whether an NDK is installed.
    packaging {
        jniLibs {
            keepDebugSymbols += "**/*.so"
        }
    }
}

androidComponents {
    val appVersionName = providers.gradleProperty("APP_VERSION_NAME").getOrElse("0.0.0")
    onVariants(selector().all()) { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters
                .firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier ?: "universal"
            output.outputFileName.set("piscesplayer-${abi}-${appVersionName}-${variant.buildType}.apk")
        }

        variant.sources.assets?.addGeneratedSourceDirectory(
            copyChangelog,
            CopyAssetFile::outputDirectory,
        )
        variant.sources.assets?.addGeneratedSourceDirectory(copyAppLicense, CopyAssetFile::outputDirectory)
        variant.sources.assets?.addGeneratedSourceDirectory(copyAppNotice, CopyAssetFile::outputDirectory)

        val generateBuildInfo = tasks.register<GenerateBuildInfo>(
            "generateBuildInfo${variant.name.replaceFirstChar { it.uppercase() }}",
        ) {
            // WorkBuddy's PowerShell sessions do not always have git on PATH; override with
            // -Ppixelplayer.gitExecutable=<path> or set it once in ~/.gradle/gradle.properties.
            gitExecutable.set(providers.gradleProperty("pixelplayer.gitExecutable").getOrElse("git"))
            repositoryRoot.set(rootProject.layout.projectDirectory.asFile.absolutePath)
            versionName.set(providers.gradleProperty("APP_VERSION_NAME").getOrElse("0.0.0"))
            includeGitInfo.set(variant.buildType == "debug")
            outputDirectory.set(layout.buildDirectory.dir("generated/assets/build-info/${variant.name}"))
            // Derived from HEAD at build time, so it can never be UP-TO-DATE.
            outputs.upToDateWhen { false }
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            generateBuildInfo,
            GenerateBuildInfo::outputDirectory,
        )
    }
}

composeCompiler {
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    dexLayoutOptimization = true
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")

        if (enableComposeCompilerReports) {
            val buildDir = project.layout.buildDirectory.get().asFile.absolutePath
            freeCompilerArgs.addAll(
                "-P", "plugin:androidx.compose.compiler.plugins.kotlin:reportsDestination=$buildDir/compose_compiler_reports",
                "-P", "plugin:androidx.compose.compiler.plugins.kotlin:metricsDestination=$buildDir/compose_compiler_metrics"
            )
        }

        freeCompilerArgs.addAll(
            "-P", "plugin:androidx.compose.compiler.plugins.kotlin:stabilityConfigurationPath=${project.rootDir.absolutePath}/app/compose_stability.conf"
        )
    }
}

dependencies {
    implementation("io.github.pisces312:soundscape:0.1.0")
    implementation("io.github.pisces312:soundscape-noise:0.1.0")
    implementation("io.github.pisces312:serendipity:0.1.0")
    implementation("io.github.pisces312:rhythm:0.1.0")
    implementation("io.github.pisces312:music:0.1.0")
    implementation("io.github.pisces312:inference-onnx:0.1.0")
    implementation("io.github.pisces312:car-lyrics-android:0.1.0")
    implementation(libs.onnxruntime.android)
    implementation(files(prepareSherpaRuntime.flatMap { it.archive }).builtBy(prepareSherpaRuntime))

    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.profileinstaller)
    "baselineProfile"(project(":baselineprofile"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.lifecycleprocess)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.material.icons.core)
    // Concrete build-dir path: a task-provider-backed file collection was not picked up by AGP's
    // compile classpath, while this form is (verified via the resolved debugCompileClasspath).
    implementation(files(layout.buildDirectory.file("generated/icons/material-icons-extended-used.jar")).builtBy(generateUsedIconJar))
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.animation)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.material)
    implementation(libs.androidx.appcompat)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.navigation.runtime.ktx)

    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(libs.androidx.paging.common)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.exoplayer.ffmpeg)
    implementation(libs.androidx.media3.exoplayer.midi)
    implementation(libs.androidx.media)
    implementation(libs.coil.compose)
    implementation(libs.taglib)
    implementation(libs.jaudiotagger)
    implementation(libs.vorbisjava.core)
    implementation(libs.androidx.graphics.shapes)

    implementation(libs.retrofit)
    implementation(libs.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.logging.interceptor)
    // bzip2 + tar for the on-demand Spleeter model download. Android has no built-in bzip2
    // decoder and this project ships no native code, so the archive is unpacked on the JVM side.
    implementation(libs.commons.compress)
    implementation(libs.gson)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.snakeyaml)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.security.crypto)
    // DocumentFile is used directly by backup/restore (BackupFileValidator, BackupManager).
    // Declared explicitly instead of relying on palette-ktx's transitive legacy-support-core-utils.
    implementation(libs.androidx.documentfile)
    // DataStore is used directly by several repositories (backup history, quiz stats,
    // AI / equalizer preferences). Declared explicitly instead of relying on
    // glance's transitive datastore-preferences. Pinned to the shared catalog version
    // so the whole project resolves one datastore line.
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.timber)
    implementation(libs.smooth.corner.rect.android.compose)
    implementation(libs.reorderables)
    implementation(libs.androidx.glance)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kuromoji.ipadic)
    implementation(libs.pinyin4j.core)
    implementation(libs.accompanist.drawablepainter)
    implementation(libs.accompanist.permissions)
    implementation(libs.capturable) {
        exclude(group = "androidx.compose.animation")
        exclude(group = "androidx.compose.foundation")
        exclude(group = "androidx.compose.material")
        exclude(group = "androidx.compose.runtime")
        exclude(group = "androidx.compose.ui")
    }

    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.params)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testImplementation(testFixtures("io.github.pisces312:rhythm:0.1.0"))
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.vintage.engine)
    testRuntimeOnly(libs.junitplatformlauncher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.truth)
    testImplementation(libs.org.json)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    testImplementation(kotlin("test"))

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.mockk.android)
    androidTestImplementation(libs.worktesting)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.uiautomator)

    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.ui.tooling)
    // `ui-test-manifest` contributes the `androidx.activity.ComponentActivity` that
    // `createComposeRule()` launches. The instrumented tests run on `debug`, so this variant needs
    // it - without it every Compose test dies with "Unable to resolve activity".
    debugImplementation(libs.androidx.ui.test.manifest)

    constraints {
        implementation(libs.netty.common)
        implementation(libs.netty.handler)
        implementation(libs.netty.codec.http)
        implementation(libs.netty.codec.http2)
        implementation(libs.bouncycastle.bcprov)
        implementation(libs.bouncycastle.bcpkix)
        implementation(libs.commons.lang3)
        implementation(libs.jdom2)
        implementation(libs.jose4j)
        implementation(libs.apache.httpclient)
        // `glance-appwidget` -> `compose-remote` asks for `graphics-path:1.1.0-rc01`. Gradle only
        // picks the highest *request* in the graph and never promotes a release candidate to the
        // released version on its own, so pin the stable line here.
        implementation(libs.androidx.graphics.path)
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
