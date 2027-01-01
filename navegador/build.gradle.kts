plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Navegador Moderno: app separado (motor do Firefox, GeckoView) que o Meu Player abre para os
// sites que o navegador interno do celular não consegue mostrar. Fica fora do Meu Player para
// ele continuar pequeno (12 MB); só quem precisa instala este (~95 MB).
android {
    namespace = "com.meuapp.navegador"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.meuapp.navegador"
        minSdk = 26          // o motor pede Android 8+
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // mesma chave fixa do Meu Player: atualizações instalam por cima
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    // só as bibliotecas de celular de 64 bits, comprimidas (APK bem menor)
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += listOf("lib/x86/**", "lib/x86_64/**", "lib/armeabi-v7a/**")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    // versão 133: compatível com as bibliotecas usadas aqui (as mais novas exigem atualizar o projeto)
    implementation("org.mozilla.geckoview:geckoview:133.+")
}
