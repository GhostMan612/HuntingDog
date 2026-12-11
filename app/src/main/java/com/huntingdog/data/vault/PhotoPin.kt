// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import kotlinx.serialization.Serializable

// REA pass 2, pattern 9G (Locus Map 4.37.1, proprietary — ideas-only):
// points carry photos taken at capture ("Add photo point", "Set the new
// photo as the point icon?"), and points exported to KML carry their
// photos with a configurable default width
// (pref_export_photo_width_desc). Fresh Kotlin reimplementation from the
// behavioral spec in ~/workspace/huntingdog/rea/pass2-workers/
// locus-map-decomp.md — no Locus code, no decompiled output, nothing
// pasted from the binary. The moderated-community-photo queue and the
// Mapillary photo layer are server-side and are NOT copied.
//
// A photo is an attachment on a pin, not a Room entity yet: it is carried
// in memory and in KML exchange (ExtendedData JSON + <img> in the
// Placemark description), the same staging the pin-group model used
// before its migration landed. Persisting photos needs a Room migration +
// a regenerated app/schemas/.../5.json, which requires the Android
// toolchain; that is the follow-up, not this PR. The image bytes live
// under the vault's private files dir; only the vault-relative path is
// stored, never an absolute path — a KML export must not leak device
// paths, and an import must not be able to point at arbitrary files.
@Serializable
data class PhotoAttachment(
    val id: String,
    val pinId: String,
    val relPath: String,
    val capturedAtUtc: Long,
    val lat: Double,
    val lon: Double,
    val caption: String = "",
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val useAsIcon: Boolean = false
)

// KML photo export width (Locus pref_export_photo_width_desc): the <img>
// width in the Placemark description balloon. Export-time only — it is
// not stored on the photo, so re-exporting at another width needs no
// data change. The photo file itself is exported beside the .kml; the
// <img> src is the file name, while the full vault-relative path survives
// in the ExtendedData JSON for HuntingDog re-import.
object PhotoKmlExport {
    const val DEFAULT_WIDTH_PX = 400
    const val MIN_WIDTH_PX = 64
    const val MAX_WIDTH_PX = 2048

    fun requireWidth(widthPx: Int): Int {
        require(widthPx in MIN_WIDTH_PX..MAX_WIDTH_PX) {
            "KML photo width must be $MIN_WIDTH_PX..$MAX_WIDTH_PX px"
        }
        return widthPx
    }
}

object PhotoPinPolicy {
    const val MAX_CAPTION_CHARS = 512
    const val MAX_PATH_CHARS = 512
    const val MAX_PHOTOS_PER_PIN = 8

    fun forStorage(photo: PhotoAttachment): PhotoAttachment {
        require(photo.id.isNotBlank() && photo.pinId.isNotBlank()) { "Photo ID and pin ID are required" }
        require(photo.relPath.isNotBlank() && photo.relPath.length <= MAX_PATH_CHARS) {
            "Photo path is required and at most $MAX_PATH_CHARS characters"
        }
        require(isVaultRelativePath(photo.relPath)) {
            "Photo path must be vault-relative (no absolute path, no '..', no backslash)"
        }
        require(photo.lat.isFinite() && photo.lat in -90.0..90.0) { "Invalid photo latitude" }
        require(photo.lon.isFinite() && photo.lon in -180.0..180.0) { "Invalid photo longitude" }
        require(photo.capturedAtUtc >= 0) { "Photo capture time must not be negative" }
        require(photo.caption.length <= MAX_CAPTION_CHARS) { "Photo caption exceeds $MAX_CAPTION_CHARS characters" }
        require(photo.widthPx == null || photo.widthPx > 0) { "Photo width must be positive" }
        require(photo.heightPx == null || photo.heightPx > 0) { "Photo height must be positive" }
        return photo
    }

    fun isVaultRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith("/") || path.contains('\\') || path.contains('\u0000')) return false
        val segments = path.split("/")
        return segments.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    // "Add photo point": the pin IS the capture location — a photo taken
    // in the field drops a pin exactly where the shutter fired, stamped
    // with the capture time. Title falls back caption -> file name. The
    // new pin is PRIVATE_VAULT until the user shares it, like any pin.
    fun photoPoint(photo: PhotoAttachment, title: String? = null): VaultPin {
        val stored = forStorage(photo)
        val name = title?.takeIf { it.isNotBlank() }
            ?: stored.caption.takeIf { it.isNotBlank() }
            ?: stored.relPath.substringAfterLast("/")
        return VaultPin(
            id = "photo-point-${stored.id}",
            type = PinType.TRAIL_MARKER,
            title = name,
            lat = stored.lat,
            lon = stored.lon,
            notes = stored.caption,
            createdAtUtc = stored.capturedAtUtc,
            updatedAtUtc = stored.capturedAtUtc
        )
    }

    // A pin's photos, validated and deterministically ordered. Enforces
    // the per-pin cap so one pin cannot bloat a KML export past the size
    // budget with attachments.
    fun photosForPin(photos: List<PhotoAttachment>, pinId: String): List<PhotoAttachment> {
        val mine = photos.filter { it.pinId == pinId }.map(::forStorage).sortedBy { it.id }
        require(mine.size <= MAX_PHOTOS_PER_PIN) { "Pin $pinId exceeds $MAX_PHOTOS_PER_PIN photos" }
        return mine
    }
}
