/*
 * MIT License
 *
 * Copyright (c) 2025-2026 Mikhail Angelov
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * ---
 * Provenance (REA auto-copy, 8 Dec 2026):
 * Adapted from mikhail-angelov/2maps-and, master commit
 * 9359cd29025359c3561d22106586df100e2fe4c8, file
 * app/src/main/java/com/bconf/a2maps_and/location/GpxLogger.kt (4,242 bytes).
 * Source repo license verified live as MIT (LICENSE, "Copyright (c) 2025-2026
 * Mikhail Angelov"). Target repo HuntingDog is also MIT, no conflict.
 *
 * Adaptations from the source, nothing else:
 * - Package com.bconf.a2maps_and.location -> com.huntingdog.core.track.
 * - GPX <gpx> creator string now names HuntingDog and the 2maps-and origin
 *   instead of "2Maps-And"; the file header above keeps the full MIT notice.
 * - No behaviour change: same one-file-per-session writer, same <trkpt>
 *   fields (lat/lon, ele, time, hdop, course, speed), same filesDir/gpx
 *   directory (shared by convention with a future track reader).
 *
 * NOT wired in: no caller exists yet in HuntingDog. The intended caller is
 * the track-recording foreground service (open draft PR #44,
 * TrackRecordingService): call startGpxLogging() when recording starts,
 * appendGpxTrackPoint(location) per fix, stopGpxLogging() when it stops.
 * No GPX reader / track display is included — see docs/rea/2maps-and-gpx-logger.md.
 * Android-device runtime untested.
 */

package com.huntingdog.core.track

import android.content.Context
import android.location.Location
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Writes one GPX file per session; [prefix] tells manual recordings from navigation ones. */
class GpxLogger(private val context: Context, private val prefix: String = "track") {

    private var gpxFileWriter: FileWriter? = null
    // Define the directory in a centralized way, matching TrackViewModel
    private val gpxDir = File(context.filesDir, "gpx")


    fun startGpxLogging() {
        if (gpxFileWriter != null) {
            Log.w("GpxLogger", "GPX logging is already active. Finalizing previous log.")
            stopGpxLogging()
        }

        // Ensure the 'gpx' directory exists.
        if (!gpxDir.exists()) {
            if (gpxDir.mkdirs()) {
                Log.i("GpxLogger", "Created gpx directory at: ${gpxDir.absolutePath}")
            } else {
                Log.e("GpxLogger", "Failed to create gpx directory.")
                return // Stop if directory creation fails
            }
        }


        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val fileName = "${prefix}_$timeStamp.gpx"
        // Create the file inside the internal 'gpx' directory
        val gpxFile = File(gpxDir, fileName)

        try {
            gpxFileWriter = FileWriter(gpxFile)
            // Write GPX header
            gpxFileWriter?.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            gpxFileWriter?.append("<gpx version=\"1.1\" creator=\"HuntingDog - GPX writer adapted from 2maps-and (MIT, https://github.com/mikhail-angelov/2maps-and)\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">\n")
            gpxFileWriter?.append("<metadata>\n")
            gpxFileWriter?.append("  <name>$fileName</name>\n")
            gpxFileWriter?.append("</metadata>\n")
            gpxFileWriter?.append("<trk>\n")
            gpxFileWriter?.append("  <name>Location Track</name>\n")
            gpxFileWriter?.append("  <trkseg>\n")
            Log.i("GpxLogger", "Started GPX logging to ${gpxFile.absolutePath}")
        } catch (e: IOException) {
            Log.e("GpxLogger", "Error initializing GPX file", e)
            gpxFileWriter = null
        }
    }

    fun appendGpxTrackPoint(location: Location) {
        gpxFileWriter?.let { writer ->
            try {
                val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.format(Date(location.time))
                writer.append("    <trkpt lat=\"${location.latitude}\" lon=\"${location.longitude}\">\n")
                writer.append("      <ele>${location.altitude}</ele>\n")
                writer.append("      <time>$time</time>\n")
                if (location.hasAccuracy()) {
                    writer.append("      <hdop>${location.accuracy}</hdop>\n")
                }
                if (location.hasBearing()) {
                    writer.append("      <course>${location.bearing}</course>\n")
                }
                if (location.hasSpeed()) {
                    writer.append("      <speed>${location.speed}</speed>\n")
                }
                writer.append("    </trkpt>\n")
            } catch (e: IOException) {
                Log.e("GpxLogger", "Error writing GPX track point", e)
            }
        }
    }

    fun stopGpxLogging() {
        gpxFileWriter?.let { writer ->
            try {
                writer.append("  </trkseg>\n")
                writer.append("</trk>\n")
                writer.append("</gpx>\n")
                writer.flush()
                writer.close()
                Log.i("GpxLogger", "Finalized GPX log.")
            } catch (e: IOException) {
                Log.e("GpxLogger", "Error finalizing GPX file", e)
            } finally {
                gpxFileWriter = null
            }
        }
    }
}
