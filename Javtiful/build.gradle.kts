version = 17

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Watch more than 60,000 Full HD JAV Online For Free at Javtiful. Requires the JavExtractors plugin."
    status = 1
    tvTypes = listOf("NSFW")
    iconUrl =
        "https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://javtiful.com/main&size=128"
}

// The catalog and parser are shared with JavStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/javtifulsource")
