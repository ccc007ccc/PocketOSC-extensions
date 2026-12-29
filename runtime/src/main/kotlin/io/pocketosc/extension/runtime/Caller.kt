package io.pocketosc.extension.runtime

import android.content.pm.PackageManager

/** Release builds only serve the signed PocketOSC application. No host credential is transferred. */
internal fun PackageManager.acceptHost(uid: Int): Boolean {
    val packages = getPackagesForUid(uid) ?: return false
    if (BuildConfig.DEBUG && packages.any { it == "io.pocketosc.check" || it == "io.pocketosc.debug" }) return true
    return "io.pocketosc" in packages &&
        hasSigningCertificate("io.pocketosc", RELEASE_CERTIFICATE, PackageManager.CERT_INPUT_SHA256)
}

// Public signing certificate fingerprint of io.pocketosc 0.6.7.
private val RELEASE_CERTIFICATE =
    "525eb334c04870ec80c93edde1781cf6e56f79688fb38d1dd667d74a4e8fd814".hexToByteArray()
