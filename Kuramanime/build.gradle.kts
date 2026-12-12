version = 2

cloudstream {
    description = "Indonesian-subbed anime from Kuramanime"
    authors = listOf("suhwr")
    status = 1
    tvTypes = listOf("Anime", "AnimeMovie", "OVA")
    language = "id"
    iconUrl = "https://www.google.com/s2/favicons?domain=kuramanime.ing&sz=%size%"
}

dependencies {
    // CloudStream ships Rhino 1.8.1; the site's player token comes from a script that has to be run.
    "compileOnly"("org.mozilla:rhino:1.8.1")
    "testImplementation"("org.mozilla:rhino:1.8.1")
}
