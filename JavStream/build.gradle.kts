import java.util.Properties

version = 17

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "#1 best extension for JAV: ThePornDB catalog, played from SexTB, Javtiful, MissAV, JavGG, SupJav, JavFC2, JavHD, LtxJav and your MyPikPak share at once. Requires the JavExtractors plugin; MyPikPak links need the API key set in the MyPikPak plugin."
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("NSFW")
    iconUrl =
        "https://t3.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://theporndb.net/&size=128"
}

// ThePornDB API key: PORNDB_API_KEY from local.properties, else the environment. It ships inside the .cs3, and without
// it the catalog can't load.
val porndbKey: String = run {
    val props = Properties()
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { props.load(it) }
    (props.getProperty("PORNDB_API_KEY") ?: System.getenv("PORNDB_API_KEY") ?: "").trim()
}

android {
    buildFeatures {
        buildConfig = true
    }
    defaultConfig {
        buildConfigField("String", "PORNDB_API_KEY", "\"${porndbKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }
}

// The MyPikPak proxy client, catalog models and parser are shared with the MyPikPak plugin.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/mypikpak")

android.sourceSets.getByName("main").kotlin.directories.add("../shared/ltxjavsource")
