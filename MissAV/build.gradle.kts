version = 7

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Best Japan AV porn site, free forever, high speed, no lag, over 100,000 videos with daily update. Requires the JavExtractors plugin."
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("NSFW")
    iconUrl = "https://missav.ws/missav/logo-square.png"
}

// The catalog and parser are shared with JavStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/missavsource")
