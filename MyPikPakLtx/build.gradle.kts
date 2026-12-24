import java.util.Properties

version = 2

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "JAV-LTX collection PikPak share (actress folders, 5,000+ restored videos), played in full through your mypikpak-proxy Worker. Browse by actress, search by name or video code. Uses the proxy URL and API key set in the 98Tang PikPak plugin (or here)."
    status = 1
    tvTypes = listOf("NSFW")
    iconUrl = "https://www.google.com/s2/favicons?domain=mypikpak.com&sz=%size%"

    requiresResources = true
    isCrossPlatform = false
}

// Build-time default for the proxy API key: MYPIKPAK_KEY from local.properties, else the environment, else empty
// (then the key must be set in the settings, or in the MyPikPak plugin: both use one preferences file).
// A key baked in here ships inside the .cs3.
val mypikpakKey: String = run {
    val props = Properties()
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { props.load(it) }
    props.getProperty("MYPIKPAK_KEY") ?: System.getenv("MYPIKPAK_KEY") ?: ""
}

android {
    buildFeatures {
        buildConfig = true
    }
    defaultConfig {
        buildConfigField("String", "MYPIKPAK_KEY", "\"${mypikpakKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
}

dependencies {
    implementation("com.google.android.material:material:1.13.0")
    testImplementation("junit:junit:4.13.2")
}

// The settings sheet is shared: src/main/res is a symlink to shared/settingsui/res. The proxy client, models and
// parser are shared with MyPikPak and JavStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/settingsui")
android.sourceSets.getByName("main").kotlin.directories.add("../shared/mypikpak")
