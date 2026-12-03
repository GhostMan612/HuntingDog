// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

data class ParcelInfo(
    val parcelId: String,
    val ownerName: String?,
    val isPublicLand: Boolean,
    val managingAgency: String?,
    val acres: Double?
)

interface ParcelLayerProvider {
    suspend fun lookupParcel(lat: Double, lon: Double): Result<ParcelInfo?>
    fun tileSourceUri(): String
}
