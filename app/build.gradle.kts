import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val abiMode: String = (project.findProperty("abiMode") as String?) ?: "arm64"
val isReleaseAbiMode: Boolean = abiMode == "release"

val ciKeystoreFile: String? = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val ciKeystorePassword: String? = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val ciKeyAlias: String? = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
val ciKeyPassword: String? = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.birmessenger.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.birmessenger.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 31
        versionName = "0.3.1"
        manifestPlaceholders["appAuthRedirectScheme"] = "com.birmessenger.oauth"

        if (!isReleaseAbiMode) {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    splits {
        abi {
            isEnable = isReleaseAbiMode
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = isReleaseAbiMode
        }
    }

    signingConfigs {
        if (ciKeystoreFile != null && ciKeystorePassword != null && ciKeyAlias != null && ciKeyPassword != null) {
            create("release") {
                storeFile = file(ciKeystoreFile)
                storePassword = ciKeystorePassword
                keyAlias = ciKeyAlias
                keyPassword = ciKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libc++_shared.so")
        }
        resources {
            pickFirsts +=
                listOf(
                    "META-INF/mailcap.default",
                    "META-INF/mimetypes.default",
                    "META-INF/javamail.providers",
                    "META-INF/javamail.address.map",
                    "META-INF/javamail.charset.map",
                )
            excludes +=
                listOf(
                    "META-INF/DEPENDENCIES",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/*.kotlin_module",
                    "META-INF/*.version",
                    "META-INF/INDEX.LIST",
                    "META-INF/AL2.0",
                    "META-INF/LGPL2.1",
                    "DebugProbesKt.bin",
                    "org/bouncycastle/**",
                )
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

configurations
    .matching { !it.name.contains("lint", ignoreCase = true) }
    .configureEach {
        exclude(group = "xpp3")
        exclude(group = "org.codelibs", module = "xpp3")
        exclude(group = "com.google.protobuf", module = "protobuf-java")
    }

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.protocolApi)
    implementation(projects.core.security)
    implementation(projects.core.database)
    implementation(projects.core.designsystem)
    implementation(projects.core.service)
    implementation(projects.core.domain)
    implementation(projects.core.telecom)
    implementation(projects.protocol.fake)
    implementation(projects.protocol.matrix)
    implementation(projects.protocol.xmpp)
    implementation(projects.protocol.irc)
    implementation(projects.protocol.deltachat)
    implementation(projects.protocol.email)
    implementation(projects.protocol.sms)
    implementation(projects.protocol.sip)
    implementation(projects.protocol.mumble)
    implementation(projects.feature.inbox)
    implementation(projects.feature.contacts)
    implementation(projects.feature.conversation)
    implementation(projects.feature.onboarding)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    testImplementation(libs.junit)
}
