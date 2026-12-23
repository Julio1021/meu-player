plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.meuapp.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.meuapp.player"
        minSdk = 24
        targetSdk = 35
        versionCode = 267
        versionName = "13.5"
    }

    // Chave fixa: sem ela, cada compilação no GitHub gera uma assinatura nova
    // e o Android recusa instalar a atualização por cima da versão anterior.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        // Versão compatível (meu-player-compat.apk): a mesma do app + o navegador moderno embutido
        // (GeckoView, motor do Firefox), para celulares com navegador interno antigo. Mesmo id e
        // mesma assinatura: uma instala por cima da outra. A versão normal (debug) não muda nada.
        create("compat") {
            initWith(getByName("debug"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
    }

    // Versão compatível: a extensão do navegador moderno leva o espião do app (o mesmo espiao.js
    // da aba Site), gerado na compilação para nunca ficar diferente do original.
    sourceSets {
        getByName("compat") { assets.srcDir(layout.buildDirectory.dir("gerado/gecko-assets")) }
    }

    // O motor vem só com as bibliotecas de celular de 64 bits (o celular antigo é de 64 bits); as de
    // 32 bits e as de computador (x86) ficam de fora, para o APK compatível ficar bem menor.
    // Comprimidas no APK (o app normal não tem nenhuma, então nada muda nele).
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // só na versão compatível (ver buildTypes "compat")
    "compatImplementation"("org.mozilla.geckoview:geckoview:133.+")

    testImplementation("junit:junit:4.13.2")
    // org.json de verdade nos testes (o do Android é só uma "casca" fora do celular)
    testImplementation("org.json:json:20240303")
}

// espiao.js → assets/mp_gecko/espiao_texto.js (texto do espião numa variável, para a extensão pôr na página)
val gerarEspiaoGecko by tasks.registering {
    val entrada = file("src/main/assets/espiao.js")
    val saida = layout.buildDirectory.file("gerado/gecko-assets/mp_gecko/espiao_texto.js")
    inputs.file(entrada)
    outputs.file(saida)
    doLast {
        val f = saida.get().asFile
        f.parentFile.mkdirs()
        f.writeText("var MP_ESPIAO = " + groovy.json.JsonOutput.toJson(entrada.readText()) + ";\n")
    }
}
tasks.configureEach {
    if (name.contains("Compat") && (name.contains("Assets") || name.startsWith("lint"))) dependsOn(gerarEspiaoGecko)
}
