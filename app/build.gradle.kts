import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Уеб приложението (index.html + икони) се взима от папката на сайта при всяко билдване.
// По подразбиране: ../NorbekovEyes/app до този проект; друго място: -PwebDir=<път>
val webDir: File = (project.findProperty("webDir") as String?)?.let { file(it) }
    ?: rootProject.file("../NorbekovEyes/app")
val webOut = layout.buildDirectory.dir("generated/web")

val copyWeb by tasks.registering(Copy::class) {
    from(webDir) {
        include("index.html", "icon-192.png", "icon-512.png", "manifest.json")
        // sw.js не влиза: в приложението файловете са вградени и не трябва кеш на service worker
    }
    into(webOut.map { it.dir("www") })
    doFirst { require(webDir.resolve("index.html").exists()) { "Няма index.html в $webDir" } }
}

val keyProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "bg.norbekov.ochi"
    compileSdk = 35
    defaultConfig {
        applicationId = "bg.norbekov.ochi"
        minSdk = 26
        targetSdk = 35
        versionCode = (project.findProperty("vCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("vName") as String?) ?: "1.0"
        // за тест на емулатора: -PupdateUrl=http://10.0.2.2:<порт>/latest.json
        val updateUrl = (project.findProperty("updateUrl") as String?)
            ?: "https://api.github.com/repos/TomasBelchev/norbekov-ochi/releases/latest"
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        manifestPlaceholders["cleartext"] = updateUrl.startsWith("http://").toString()
        // само за автоматичните тестове: -PwebDebug=true (отдалечено отстраняване на грешки в WebView)
        buildConfigField("boolean", "WEB_DEBUG", ((project.findProperty("webDebug") as String?) == "true").toString())
    }
    signingConfigs {
        create("release") {
            if (keyProps.isNotEmpty()) {
                storeFile = rootProject.file("keystore/" + keyProps.getProperty("storeFile"))
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    sourceSets["main"].assets.srcDir(webOut)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

tasks.named("preBuild") { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
