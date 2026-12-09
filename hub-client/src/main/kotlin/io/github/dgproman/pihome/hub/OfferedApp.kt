package io.github.dgproman.pihome.hub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The Android app a hub offers, as `GET /app/android.json` describes it.
 *
 * The hub keeps the latest release of this app, so a phone can update from the
 * hub it already trusts. [versionCode] is what to compare with the running app's;
 * it is null from a hub too old to say, or that could not read it from the file.
 */
@Serializable
data class OfferedApp(
    val sha256: String,
    val size: Long,
    @SerialName("version_code") val versionCode: Long? = null,
    @SerialName("version_name") val versionName: String? = null,
)
