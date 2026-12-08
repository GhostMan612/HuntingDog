// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Adapted from Organic Maps MapManager.java (organicmaps/organicmaps, repo head
// 389c466, Apache License 2.0): the download-queue structure — StorageCallbackData,
// Progress, StorageCallback, startDownload / retryDownload / startUpdate, the
// free-space gate, and overall-progress math. The native* JNI methods in
// MapManager.java are Organic Maps C++ and were NOT copied; the space/size checks
// here are reimplemented in pure Kotlin against this pack directory's usable
// space. No Organic Maps map data (.mwm) is involved, so the .mwm data license
// does not apply. Apache-2.0 attribution only; HuntingDog itself stays MIT.

package com.huntingdog.core.map

import java.io.File

/**
 * Download state of one pack in the queue. Mirrors the CountryItem STATUS_*
 * values MapManager reports through [StorageCallbackData], reduced to the states
 * a HuntingDog pack (always a leaf node — there is no catalogue group tree)
 * can be in.
 */
enum class PackDownloadStatus {
    QUEUED,
    DOWNLOADING,
    DONE,
    FAILED,
    CANCELLED
}

/** Why a download failed. Codes mirror the CountryItem ERROR_* shape (0 = none). */
enum class PackDownloadError(val code: Int) {
    NONE(0),
    NOT_ENOUGH_SPACE(1),
    NETWORK(2),
    IO(3),
    INVALID_PACK(4),
    CANCELLED(5)
}

/**
 * Snapshot of a pack status change. Adapted from MapManager.StorageCallbackData
 * (countryId, status, errorCode, isLeafNode). HuntingDog packs have no group
 * tree, so [isLeafNode] is always true and defaults to it.
 */
data class StorageCallbackData(
    val packId: String,
    val newStatus: PackDownloadStatus,
    val errorCode: PackDownloadError,
    val isLeafNode: Boolean = true
)

/**
 * Byte progress of one pack download. Adapted from MapManager.Progress, which
 * tracks map (mwm) and terrain (twm) bytes separately; a HuntingDog pack is a
 * single file, so one downloaded/total pair is enough. [percent] guards a zero
 * total, as MapManager's StorageCallback docs warn the UI to do.
 */
data class Progress(val downloadedBytes: Long, val totalBytes: Long) {
    init {
        require(downloadedBytes >= 0) { "downloadedBytes must not be negative" }
        require(totalBytes >= 0) { "totalBytes must not be negative" }
    }

    /** 0..100; 0 when [totalBytes] is 0. Downloaded bytes are clamped to the total. */
    fun percent(): Int =
        if (totalBytes == 0L) 0 else ((100.0 * downloadedBytes.coerceAtMost(totalBytes)) / totalBytes).toInt()
}

/**
 * Download callbacks, adapted from MapManager.StorageCallback. Register with
 * [PackDownloadQueue.subscribe]; the returned slot id unregisters with
 * [PackDownloadQueue.unsubscribe]. Callbacks fire synchronously on the thread
 * that mutates the queue — the caller owns threading, as MapManager callers own
 * the main thread.
 */
interface StorageCallback {
    /** Reports changed pack statuses. Refresh the affected packs, not just one. */
    fun onStatusChanged(data: List<StorageCallbackData>)

    /** Reports byte counts for a pack; guard a zero total in progress UI. */
    fun onProgress(packId: String, progress: Progress)
}

/**
 * Download queue for offline map packs, adapted from Organic Maps'
 * MapManager.java (Apache-2.0, see the file header).
 *
 * This is the queue, progress-reporting, retry, and free-space-gate half of
 * MapManager. It owns no transport: the caller moves the bytes (a future
 * downloader, or [OfflineMapPackManager.register] for local import) and reports
 * them through [beginDownload]/[reportProgress]/[complete]/[fail]. That keeps
 * this class pure Kotlin and unit-testable with no Android APIs beyond
 * [File.usableSpace].
 *
 * The free-space gate mirrors MapManager.nativeHasSpaceToDownloadAmount /
 * nativeHasSpaceToDownloadCountry / nativeHasSpaceToUpdate: [startDownload]
 * and [startUpdate] refuse to queue when [freeSpaceBytes] is below the pack
 * size, and report the refusal as FAILED / NOT_ENOUGH_SPACE through the
 * status callback instead of failing silently.
 */
class PackDownloadQueue(
    private val directory: File,
    private val freeSpaceBytes: () -> Long = { directory.usableSpace }
) {
    private data class Entry(
        var status: PackDownloadStatus,
        var downloadedBytes: Long,
        var totalBytes: Long,
        var error: PackDownloadError
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val callbacks = LinkedHashMap<Int, StorageCallback>()
    private var nextSlot = 1

    /** Registers [callback]; returns a slot id for [unsubscribe]. */
    fun subscribe(callback: StorageCallback): Int = synchronized(lock) {
        val slot = nextSlot++
        callbacks[slot] = callback
        slot
    }

    /** Unregisters the callback installed by [subscribe]. */
    fun unsubscribe(slot: Int) {
        synchronized(lock) { callbacks.remove(slot) }
    }

    private fun emitStatus(data: StorageCallbackData) {
        val snapshot = synchronized(lock) { callbacks.values.toList() }
        snapshot.forEach { it.onStatusChanged(listOf(data)) }
    }

    private fun emitProgress(packId: String, progress: Progress) {
        val snapshot = synchronized(lock) { callbacks.values.toList() }
        snapshot.forEach { it.onProgress(packId, progress) }
    }

    /**
     * Queues a pack for download. Mirrors MapManager.startDownload(countryId):
     * the free-space gate runs first — when there is not enough space the pack
     * is reported FAILED / NOT_ENOUGH_SPACE and this returns false. A pack
     * that is already DONE is left alone and this returns true.
     */
    fun startDownload(packId: String, totalBytes: Long): Boolean {
        require(totalBytes >= 0) { "totalBytes must not be negative" }
        val emitted: StorageCallbackData = synchronized(lock) {
            val existing = entries[packId]
            if (existing != null && existing.status == PackDownloadStatus.DONE) {
                return true
            }
            if (!hasSpaceToDownloadAmount(totalBytes)) {
                val entry = Entry(PackDownloadStatus.FAILED, 0L, totalBytes, PackDownloadError.NOT_ENOUGH_SPACE)
                entries[packId] = entry
                StorageCallbackData(packId, PackDownloadStatus.FAILED, PackDownloadError.NOT_ENOUGH_SPACE)
            } else {
                entries[packId] = Entry(PackDownloadStatus.QUEUED, 0L, totalBytes, PackDownloadError.NONE)
                StorageCallbackData(packId, PackDownloadStatus.QUEUED, PackDownloadError.NONE)
            }
        }
        emitStatus(emitted)
        return emitted.newStatus != PackDownloadStatus.FAILED
    }

    /**
     * Queues several packs. Mirrors MapManager.startDownload(String[]). Returns
     * the ids that were accepted; rejected ids are reported FAILED /
     * NOT_ENOUGH_SPACE through the status callback.
     */
    fun startDownload(packs: List<Pair<String, Long>>): List<String> =
        packs.filter { (packId, totalBytes) -> startDownload(packId, totalBytes) }.map { it.first }

    /**
     * Requeues a failed download. Mirrors MapManager.retryDownload(countryId).
     * Progress resets to zero. Returns false when the pack is not in FAILED
     * state (nothing to retry).
     */
    fun retryDownload(packId: String): Boolean {
        val data: StorageCallbackData = synchronized(lock) {
            val entry = entries[packId] ?: return false
            if (entry.status != PackDownloadStatus.FAILED) return false
            if (!hasSpaceToDownloadAmount(entry.totalBytes)) {
                entry.error = PackDownloadError.NOT_ENOUGH_SPACE
                StorageCallbackData(packId, PackDownloadStatus.FAILED, PackDownloadError.NOT_ENOUGH_SPACE)
            } else {
                entry.status = PackDownloadStatus.QUEUED
                entry.downloadedBytes = 0L
                entry.error = PackDownloadError.NONE
                StorageCallbackData(packId, PackDownloadStatus.QUEUED, PackDownloadError.NONE)
            }
        }
        emitStatus(data)
        return data.newStatus == PackDownloadStatus.QUEUED
    }

    /**
     * Queues an update (re-download) of an installed pack. Mirrors
     * MapManager.startUpdate(root): a DONE pack is requeued, subject to the
     * same free-space gate as [startDownload]; a pack that was never queued
     * behaves like [startDownload]. Returns false when the space gate refuses.
     */
    fun startUpdate(packId: String, totalBytes: Long): Boolean {
        require(totalBytes >= 0) { "totalBytes must not be negative" }
        val alreadyDone = synchronized(lock) { entries[packId]?.status == PackDownloadStatus.DONE }
        if (!alreadyDone) return startDownload(packId, totalBytes)
        val rejected: StorageCallbackData = synchronized(lock) {
            if (!hasSpaceToUpdate(totalBytes)) {
                val entry = entries.getValue(packId)
                entry.status = PackDownloadStatus.FAILED
                entry.error = PackDownloadError.NOT_ENOUGH_SPACE
                StorageCallbackData(packId, PackDownloadStatus.FAILED, PackDownloadError.NOT_ENOUGH_SPACE)
            } else {
                val entry = entries.getValue(packId)
                entry.status = PackDownloadStatus.QUEUED
                entry.downloadedBytes = 0L
                entry.totalBytes = totalBytes
                entry.error = PackDownloadError.NONE
                StorageCallbackData(packId, PackDownloadStatus.QUEUED, PackDownloadError.NONE)
            }
        }
        emitStatus(rejected)
        return rejected.newStatus == PackDownloadStatus.QUEUED
    }

    /**
     * Removes a queued or downloading pack from the queue. Mirrors
     * MapManager.cancel(root). Returns false when the pack is not queued.
     */
    fun cancel(packId: String): Boolean {
        val removed = synchronized(lock) { entries.remove(packId) != null }
        if (removed) emitStatus(StorageCallbackData(packId, PackDownloadStatus.CANCELLED, PackDownloadError.CANCELLED))
        return removed
    }

    /** Marks a QUEUED pack as actively downloading. Returns false when not queued. */
    fun beginDownload(packId: String): Boolean {
        val data: StorageCallbackData = synchronized(lock) {
            val entry = entries[packId] ?: return false
            if (entry.status != PackDownloadStatus.QUEUED) return false
            entry.status = PackDownloadStatus.DOWNLOADING
            StorageCallbackData(packId, PackDownloadStatus.DOWNLOADING, PackDownloadError.NONE)
        }
        emitStatus(data)
        return true
    }

    /**
     * Reports downloaded bytes for a QUEUED or DOWNLOADING pack and emits
     * [StorageCallback.onProgress]. Bytes past the total are clamped. Returns
     * the current [Progress], or null when the pack is not in the queue.
     */
    fun reportProgress(packId: String, downloadedBytes: Long): Progress? {
        require(downloadedBytes >= 0) { "downloadedBytes must not be negative" }
        val progress: Progress? = synchronized(lock) {
            val entry = entries[packId] ?: return null
            if (entry.status != PackDownloadStatus.QUEUED && entry.status != PackDownloadStatus.DOWNLOADING) return null
            entry.downloadedBytes = downloadedBytes.coerceAtMost(entry.totalBytes)
            Progress(entry.downloadedBytes, entry.totalBytes)
        }
        if (progress != null) emitProgress(packId, progress)
        return progress
    }

    /** Marks a DOWNLOADING pack DONE at its full size. Returns false when not downloading. */
    fun complete(packId: String): Boolean {
        val progress: Progress = synchronized(lock) {
            val entry = entries[packId] ?: return false
            if (entry.status != PackDownloadStatus.DOWNLOADING) return false
            entry.status = PackDownloadStatus.DONE
            entry.downloadedBytes = entry.totalBytes
            entry.error = PackDownloadError.NONE
            Progress(entry.downloadedBytes, entry.totalBytes)
        }
        emitProgress(packId, progress)
        emitStatus(StorageCallbackData(packId, PackDownloadStatus.DONE, PackDownloadError.NONE))
        return true
    }

    /** Marks a QUEUED or DOWNLOADING pack FAILED with [error]. Returns false when not queued. */
    fun fail(packId: String, error: PackDownloadError): Boolean {
        require(error != PackDownloadError.NONE) { "fail requires a non-NONE error" }
        val data: StorageCallbackData = synchronized(lock) {
            val entry = entries[packId] ?: return false
            if (entry.status != PackDownloadStatus.QUEUED && entry.status != PackDownloadStatus.DOWNLOADING) return false
            entry.status = PackDownloadStatus.FAILED
            entry.error = error
            StorageCallbackData(packId, PackDownloadStatus.FAILED, error)
        }
        emitStatus(data)
        return true
    }

    fun status(packId: String): PackDownloadStatus? = synchronized(lock) { entries[packId]?.status }
    fun progress(packId: String): Progress? = synchronized(lock) {
        entries[packId]?.let { Progress(it.downloadedBytes, it.totalBytes) }
    }
    fun error(packId: String): PackDownloadError? = synchronized(lock) { entries[packId]?.error }
    fun queuedPackIds(): List<String> = synchronized(lock) { entries.keys.toList() }

    /** Whether anything is downloading now. Mirrors MapManager.isDownloading(). */
    fun isDownloading(): Boolean = synchronized(lock) {
        entries.values.any { it.status == PackDownloadStatus.DOWNLOADING }
    }

    /**
     * Whether there is enough free space to download [bytes]. Reimplementation
     * of MapManager.nativeHasSpaceToDownloadAmount against [freeSpaceBytes]
     * (defaults to this pack directory's usable space).
     */
    fun hasSpaceToDownloadAmount(bytes: Long): Boolean {
        require(bytes >= 0) { "bytes must not be negative" }
        return freeSpaceBytes() >= bytes
    }

    /** Whether there is enough free space to download one pack of [totalBytes]. */
    fun hasSpaceToDownloadPack(totalBytes: Long): Boolean = hasSpaceToDownloadAmount(totalBytes)

    /** Whether there is enough free space to update (re-download) a pack of [totalBytes]. */
    fun hasSpaceToUpdate(totalBytes: Long): Boolean = hasSpaceToDownloadAmount(totalBytes)

    /**
     * Bytes of the given packs that are not queued or downloading yet.
     * Mirrors MapManager.nativeGetDownloadSize: unqueued packs count at full
     * size, queued/downloading packs at zero. Sizes come from the caller —
     * the queue has no catalogue to look them up in, the way MapManager's
     * native side does.
     */
    fun getDownloadSize(packSizes: Map<String, Long>): Long = synchronized(lock) {
        packSizes.entries.sumOf { (packId, totalBytes) ->
            if (entries[packId] == null) totalBytes.coerceAtLeast(0L) else 0L
        }
    }

    /**
     * Bytes left until the given packs are ready: [getDownloadSize] plus the
     * work in flight. Mirrors MapManager.nativeGetRemainingDownloadSize:
     * unqueued packs count at full size, queued packs at total minus
     * downloaded.
     */
    fun getRemainingDownloadSize(packSizes: Map<String, Long>): Long = synchronized(lock) {
        packSizes.entries.sumOf { (packId, totalBytes) ->
            val entry = entries[packId]
            if (entry == null) totalBytes.coerceAtLeast(0L)
            else (entry.totalBytes - entry.downloadedBytes).coerceAtLeast(0L)
        }
    }

    /**
     * Joint progress of the given packs, 0..100. Mirrors
     * MapManager.getOverallProgress: 0 when the joint total is 0.
     */
    fun getOverallProgress(packIds: Collection<String>): Int {
        val (downloaded, total) = getOverallProgressBytes(packIds)
        return if (total == 0L) 0 else (100.0 * downloaded / total).toInt()
    }

    /** Downloaded and total bytes across the given packs. Mirrors MapManager.getOverallProgressBytes. */
    fun getOverallProgressBytes(packIds: Collection<String>): Pair<Long, Long> = synchronized(lock) {
        var downloaded = 0L
        var total = 0L
        for (packId in packIds) {
            val entry = entries[packId] ?: continue
            downloaded += entry.downloadedBytes
            total += entry.totalBytes
        }
        downloaded to total
    }
}
