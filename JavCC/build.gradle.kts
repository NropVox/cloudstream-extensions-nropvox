version = 1

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Censored, Reducing Mosaic and English-subtitled JAV from javcc.me, 720p HLS. Plays the site's default server only (its WS, 4F and HV servers are not supported)."
    status = 1
    tvTypes = listOf("NSFW")
    iconUrl = "https://www.google.com/s2/favicons?domain=javcc.me&sz=%size%"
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
