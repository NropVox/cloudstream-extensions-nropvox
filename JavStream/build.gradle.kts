version = 19

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "#1 best extension for JAV: the SexTB, MissAV, SupJav or Javtiful catalog (your pick in settings), played from SexTB, Javtiful, MissAV, JavGG, SupJav, JavFC2, JavHD, LtxJav and your MyPikPak share at once. Requires the JavExtractors plugin; MyPikPak links need the API key set in the MyPikPak plugin."
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("NSFW")
    iconUrl =
        "https://t3.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://sextb.net/&size=128"
}

// The MyPikPak proxy client, catalog models and parser are shared with the MyPikPak plugin.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/mypikpak")

android.sourceSets.getByName("main").kotlin.directories.add("../shared/ltxjavsource")

// The catalogs JavStream can browse: each is the code of that site's own provider.
listOf("sextbsource", "missavsource", "supjavsource", "javtifulsource").forEach {
    android.sourceSets.getByName("main").kotlin.directories.add("../shared/$it")
}
