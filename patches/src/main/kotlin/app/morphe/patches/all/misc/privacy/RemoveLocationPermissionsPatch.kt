package app.morphe.patches.all.misc.privacy

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml

private val LOCATION_PERMISSIONS = setOf(
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
)

/**
 * An app that does not declare a location permission can neither ask for it nor be
 * granted it, so Android answers its location requests as denied and never shows the
 * prompt. Apps that already handle a denied permission keep working, with whatever
 * they derive from location (regional content, nearby results) coming from elsewhere.
 */
@Suppress("unused")
val removeLocationPermissionsPatch = patch(
    name = "Remove location permissions",
    description = "Removes the permissions to read the device location, so the app can never ask for it or read it.",
    default = false,
) {
    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("uses-permission")
                .filter { it.attribute("android:name") in LOCATION_PERMISSIONS }
                .toList()
                .forEach { it.remove() }
        }
    }
}
