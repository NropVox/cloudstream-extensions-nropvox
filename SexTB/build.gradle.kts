version = 12

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "The Best Free JAV online, JAV DVD online, Stream JAV Online High Quality always updated daily. Requires the JavExtractors plugin."
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("NSFW")
    iconUrl =
        "https://t3.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://sextb.net/&size=128"
}

// The catalog and parser are shared with JavStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/sextbsource")
