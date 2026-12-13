plugins {
    alias(libs.plugins.android.application)
}

val storeLocation = providers.environmentVariable("KEY_STORE_LOCATION").orNull
val storePasswordValue = providers.environmentVariable("KEY_STORE_PASSWORD").orNull
val keyAliasValue = providers.environmentVariable("KEY_ALIAS").orNull
val keyPasswordValue = providers.environmentVariable("KEY_PASSWORD").orNull
val canSign = !providers.gradleProperty("pixelplayer.disableReleaseSigning").isPresent &&
    storeLocation != null && storePasswordValue != null && keyAliasValue != null && keyPasswordValue != null

android {
    namespace = "com.pisces312.piscesplayer.inference"
    compileSdk = 37
    defaultConfig {
        applicationId = namespace
        minSdk = 29
        targetSdk = 37
        versionCode = 3
        versionName = "1.27.0-r3"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { aidl = true }
    sourceSets.getByName("main") {
        kotlin.directories.add("shared")
        aidl.directories.add("aidl")
    }
    signingConfigs {
        if (canSign) create("release") {
            storeFile = rootProject.file(checkNotNull(storeLocation))
            storePassword = storePasswordValue
            keyAlias = keyAliasValue
            keyPassword = keyPasswordValue
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release { if (canSign) signingConfig = signingConfigs.getByName("release") }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
        }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/*.so"
    }
}

kotlin.compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
}

dependencies {
    implementation("io.github.pisces312:inference-onnx:0.1.0")
    implementation(libs.onnxruntime.android)
    implementation(libs.kotlinx.coroutines.android)
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.first { it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI }
            output.outputFileName.set(output.versionName.map { version ->
                "piscesplayer-inference-${abi.identifier}-$version.apk"
            })
        }
    }
}
