import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.birmessenger.protocol.xmpp"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
        exclude(group = "org.junit.jupiter")
        exclude(group = "org.mockito")
        exclude(group = "xpp3")
        exclude(group = "org.codelibs", module = "xpp3")
        exclude(group = "com.google.protobuf", module = "protobuf-java")
    }

dependencies {
    api(projects.core.protocolApi)
    api(projects.core.model)
    api(projects.core.common)
    implementation(projects.core.telecom)
    implementation(libs.smack.android)
    implementation(libs.smack.tcp)
    implementation(libs.smack.im)
    implementation(libs.smack.extensions)
    implementation(libs.smack.experimental)
    implementation(libs.smack.omemo)
    implementation(libs.smack.omemo.signal)
    implementation("org.whispersystems:signal-protocol-java:2.8.1")
    implementation(libs.stream.webrtc)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
