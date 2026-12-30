plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "br.com.assistentefinanceiro.data"
    // A Compose 1.13 exige 37.1 ou mais novo.
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// O teste de migração lê os esquemas exportados.
android.sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(project(":domain"))
    api(libs.room.runtime)
    implementation(libs.sqlite)
    implementation(libs.sqlcipher)
    ksp(libs.room.compiler)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.room.testing)
}
