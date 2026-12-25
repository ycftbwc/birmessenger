import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.birmessenger.core.database"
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

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

// Serialize Room schema export across variants so parallel builds never truncate 1.json.
tasks.matching { it.name == "kspReleaseKotlin" }.configureEach {
    mustRunAfter(tasks.matching { it.name == "kspDebugKotlin" })
}
tasks.matching { it.name == "kspDebugUnitTestKotlin" }.configureEach {
    mustRunAfter(tasks.matching { it.name == "kspDebugKotlin" })
}
tasks.matching { it.name == "kspReleaseUnitTestKotlin" }.configureEach {
    mustRunAfter(tasks.matching { it.name == "kspReleaseKotlin" })
}

dependencies {
    api(projects.core.model)
    api(projects.core.common)
    api(projects.core.domain)
    implementation(projects.core.security)
    api(libs.androidx.room.runtime)
    api(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlcipher.android)
    api(libs.kotlinx.serialization.json)
    api(platform(libs.koin.bom))
    api(libs.koin.core)
    api(libs.koin.android)

    testImplementation(libs.junit)
}
