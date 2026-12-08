// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.vault.TransferJournal
import com.huntingdog.core.vault.TransferPersona
import com.huntingdog.core.vault.TransferPin
import com.huntingdog.core.vault.TransferPoint
import com.huntingdog.core.vault.TransferTrack
import com.huntingdog.core.vault.VaultTransferCodec
import com.huntingdog.core.vault.VaultTransferPayload
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.TrackPoint
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import com.huntingdog.data.vault.VaultRepository
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultTransferDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun encryptedTransferRoundTripsOnDevice() = runBlocking {
        val token = UUID.randomUUID().toString().take(8)
        val sourceName = "transfer_src_$token.db"
        val destName = "transfer_dst_$token.db"
        val secretTitle = "Secret-Harbor-$token"
        try {
            val payload = VaultDatabase.open(context, sourceName).useVault { sourceDb ->
                val dao = sourceDb.dao()
                dao.insertPin(
                    VaultPolicy.forStorage(
                        VaultPin(
                            id = "secret-$token",
                            type = PinType.SECRET_FISHING_SPOT,
                            title = secretTitle,
                            lat = 46.8,
                            lon = -92.1,
                            visibility = PinVisibility.PRIVATE_VAULT,
                            createdAtUtc = 10L,
                            updatedAtUtc = 20L
                        )
                    )
                )
                dao.insertPin(
                    VaultPolicy.forStorage(
                        VaultPin(
                            id = "stand-$token",
                            type = PinType.STAND_BLIND,
                            title = "North Stand",
                            lat = 46.9,
                            lon = -92.2,
                            visibility = PinVisibility.TRUSTED_MESH,
                            createdAtUtc = 30L,
                            updatedAtUtc = 40L
                        )
                    )
                )
                dao.insertTrack(
                    BreadcrumbTrack(
                        id = "track-$token",
                        name = "Morning Loop",
                        points = listOf(TrackPoint(46.8, -92.1, 300.0, 15L)),
                        startedAtUtc = 15L,
                        visibility = PinVisibility.PRIVATE_VAULT
                    )
                )
                dao.insertJournal(
                    JournalEntry(
                        id = "entry-$token",
                        title = "Wind check",
                        body = "Northwest wind at daybreak.",
                        createdAtUtc = 25L
                    )
                )
                VaultTransferPayload(
                    formatVersion = VaultTransferCodec.FORMAT_VERSION,
                    exportedAtUtc = System.currentTimeMillis(),
                    sourceEdition = "free",
                    itemCounts = mapOf("pins" to 2, "tracks" to 1, "journal" to 1),
                    pins = dao.pins().map { pin ->
                        TransferPin(
                            id = pin.id, type = pin.type.name, title = pin.title,
                            lat = pin.lat, lon = pin.lon, altitudeM = pin.altitudeM,
                            facingBearingDeg = pin.facingBearingDeg, visibility = pin.visibility.name,
                            trapCheckIntervalHours = pin.trapCheckIntervalHours,
                            lastCheckedUtc = pin.lastCheckedUtc, notes = pin.notes,
                            createdAtUtc = pin.createdAtUtc, updatedAtUtc = pin.updatedAtUtc
                        )
                    },
                    tracks = dao.observeTracks().first().map { track ->
                        TransferTrack(
                            id = track.id, name = track.name,
                            points = track.points.map {
                                TransferPoint(it.lat, it.lon, it.altitudeM, it.atUtc)
                            },
                            startedAtUtc = track.startedAtUtc,
                            endedAtUtc = track.endedAtUtc,
                            visibility = track.visibility.name
                        )
                    },
                    journal = dao.journal().map { entry ->
                        TransferJournal(
                            id = entry.id, title = entry.title, body = entry.body,
                            createdAtUtc = entry.createdAtUtc, pinId = entry.pinId,
                            voiceTranscript = entry.voiceTranscript, lat = entry.lat,
                            lon = entry.lon, barometerHpa = entry.barometerHpa,
                            windDirDeg = entry.windDirDeg, windSpeedMps = entry.windSpeedMps,
                            tempC = entry.tempC, moonPhase = entry.moonPhase,
                            mediaRelPath = entry.mediaRelPath, exifStripped = entry.exifStripped
                        )
                    },
                    persona = TransferPersona("soul", "intent", "memory")
                )
            }
            val envelope = VaultTransferCodec.encrypt(
                "correct horse battery".toCharArray(),
                VaultTransferCodec.encodePayload(payload)
            )
            assertFalse(envelope.toString(Charsets.ISO_8859_1).contains(secretTitle))
            val wrong = VaultTransferCodec.decrypt("wrong horse battery!".toCharArray(), envelope)
            assertTrue(wrong.isFailure)
            val decoded = VaultTransferCodec.decrypt(
                "correct horse battery".toCharArray(), envelope
            ).getOrThrow()
            assertEquals(payload, decoded)

            VaultDatabase.open(context, destName).useVault { destDb ->
                val repo = VaultRepository(destDb.dao())
                val counts = repo.importVaultTransfer(decoded)
                assertEquals(2, counts.pins)
                assertEquals(1, counts.tracks)
                assertEquals(1, counts.journal)
                val again = repo.importVaultTransfer(decoded)
                assertEquals(counts, again)
                val pins = destDb.dao().pins()
                assertEquals(2, pins.size)
                val secret = pins.single { it.id.startsWith("secret-") }
                assertEquals(PinType.SECRET_FISHING_SPOT, secret.type)
                assertEquals(PinVisibility.PRIVATE_VAULT, secret.visibility)
                assertEquals(secretTitle, secret.title)
            }
            VaultDatabase.open(context, destName).useVault { reopened ->
                assertEquals(2, reopened.dao().pins().size)
                assertEquals(1, reopened.dao().journal().size)
            }
        } finally {
            context.deleteDatabase(sourceName)
            context.deleteDatabase(destName)
        }
    }
}
