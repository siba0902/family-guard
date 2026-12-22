package com.familyguard.app

/** A short-video / social app whose screen time ReelStop limits. */
data class Platform(val pkg: String, val label: String)

object Platforms {
    val ALL = listOf(
        Platform("com.instagram.android", "Instagram"),
        Platform("com.instagram.lite", "Instagram Lite"),
        Platform("com.google.android.youtube", "YouTube"),
        Platform("com.facebook.katana", "Facebook"),
        Platform("com.facebook.lite", "Facebook Lite"),
        Platform("com.snapchat.android", "Snapchat"),
        Platform("in.mohalla.video", "Moj"),
        Platform("com.eterno.shortvideos", "Josh"),
    )

    val byPackage: Map<String, Platform> = ALL.associateBy { it.pkg }
}
