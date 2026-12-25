import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.birmessenger.protocol.sms"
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
        exclude(group = "com.google.protobuf", module = "protobuf-java")
    }

dependencies {
    api(projects.core.protocolApi)
    api(projects.core.model)
    api(projects.core.common)
    implementation(projects.core.security)
    implementation(libs.androidx.core.ktx)
    implementation(libs.bouncycastle.prov)
    implementation(libs.signal.protocol.java)
    implementation(libs.fossify.mmslib)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
