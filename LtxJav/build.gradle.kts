version = 3

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "JAV from LtxJav: Jasna LTX restored titles, uncensored, Korean, Chinese, drama and amateur, with studio, tag and idol data. HLS plays without extra plugins; English subtitles from SubtitleCat when JavExtractors is installed."
    status = 1
    tvTypes = listOf("NSFW")
    iconUrl = "https://www.google.com/s2/favicons?domain=ltxjav.com&sz=%size%"
}

android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The in-page player reader is shared with JavStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/ltxjavsource")
