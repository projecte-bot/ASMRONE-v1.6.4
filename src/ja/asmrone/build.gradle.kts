import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

dependencies {
    testImplementation(libs.bundles.common)
    testImplementation(libs.junit)
}

keiyoushi {
    name = "ASMR One"
    versionCode = 4
    contentWarning = ContentWarning.NSFW

    source {
        lang = "ja"
        baseUrl = "https://api.asmr-100.com"
    }

    deeplink {
        host("www.asmr.one")
        host("asmr.one")
        path("/work/..*")
    }
}

// The @Source processor only applies to the main source set.
tasks.matching { it.name.startsWith("ksp") && it.name.contains("UnitTest") }.configureEach {
    enabled = false
}
