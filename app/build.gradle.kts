plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val versao = property("versao") as String
val chave = System.getenv("EF_KEYSTORE")

android {
    namespace = "br.com.estragando.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.estragando.app"
        minSdk = 29
        targetSdk = 36
        versionName = versao
        buildConfigField("String", "REPO", "\"${property("repo")}\"")
        buildConfigField("String", "PAINEL", "\"${property("painel")}\"")
        versionCode = versao.split(".").map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }
    }
    lint { checkReleaseBuilds = false }
    signingConfigs {
        if (chave != null) create("release") {
            storeFile = file(chave); storePassword = System.getenv("EF_SENHA")
            keyAlias = "estragando"; keyPassword = System.getenv("EF_SENHA")
        }
    }
    buildTypes {
        // Só o pacote de teste, que nunca é distribuído, fala com o painel ligado neste Mac.
        debug { manifestPlaceholders["semCadeado"] = "true" }
        release {
            manifestPlaceholders["semCadeado"] = "false"
            isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "regras.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions { isCoreLibraryDesugaringEnabled = true; sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    packaging { resources.excludes += setOf("kotlin/**", "META-INF/**", "**.kotlin_builtins", "DebugProbesKt.bin") }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    // O motor que conversa com o YouTube para o download (o mesmo do NewPipe, de código aberto).
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.3")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
