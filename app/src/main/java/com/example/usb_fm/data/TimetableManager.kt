package com.example.usb_fm.data

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

class TimetableManager(private val context: Context) {
    private val csvStations = mutableListOf<Station>()

    private data class CoverageStation(
        val freq: Double,
        val label: String,
        val lat: Double,
        val lon: Double
    )

    private data class CoverageLayer(
        val rows: Int,
        val cols: Int,
        val latMin: Double,
        val latMax: Double,
        val lonMin: Double,
        val lonMax: Double,
        val step: Double,
        val data: ByteArray
    )

    private var maxK = 0
    private val covStations = mutableListOf<CoverageStation>()
    private val layers = mutableListOf<CoverageLayer>()

    init {
        loadCsvData()
        loadCoverageData()
    }

    private fun loadCoverageData() {
        try {
            context.assets.open("coverage.bin").use { rawIn ->
                val dis = DataInputStream(BufferedInputStream(rawIn))

                val header = ByteArray(10)
                dis.readFully(header)
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)

                val magic = ByteArray(4)
                bb.get(magic)
                if (String(magic) != "SPLC") return

                val version = bb.short.toInt() and 0xFFFF
                if (version != 3) {
                    Log.e("TimetableManager", "Unsupported coverage.bin version: $version")
                    return
                }

                maxK = bb.get().toInt() and 0xFF
                val layerCount = bb.get().toInt() and 0xFF
                val stationCount = bb.short.toInt() and 0xFFFF

                covStations.clear()
                repeat(stationCount) {
                    val meta = ByteArray(13)
                    dis.readFully(meta)
                    val mbb = ByteBuffer.wrap(meta).order(ByteOrder.LITTLE_ENDIAN)
                    val freq = (mbb.float.toDouble() * 100.0).roundToLong() / 100.0
                    val siteLat = mbb.float.toDouble()
                    val siteLon = mbb.float.toDouble()
                    val nameLen = mbb.get().toInt() and 0xFF
                    val nameBytes = ByteArray(nameLen)
                    dis.readFully(nameBytes)
                    covStations.add(
                        CoverageStation(freq, String(nameBytes, Charsets.UTF_8), siteLat, siteLon)
                    )
                }

                layers.clear()
                repeat(layerCount) {
                    val lh = ByteArray(24)
                    dis.readFully(lh)
                    val lbb = ByteBuffer.wrap(lh).order(ByteOrder.LITTLE_ENDIAN)
                    val r = lbb.short.toInt() and 0xFFFF
                    val c = lbb.short.toInt() and 0xFFFF
                    val latMin = lbb.float.toDouble()
                    val latMax = lbb.float.toDouble()
                    val lonMin = lbb.float.toDouble()
                    val lonMax = lbb.float.toDouble()
                    val step = lbb.float.toDouble()

                    val payload = ByteArray(r * c * maxK * 3)
                    dis.readFully(payload)
                    layers.add(CoverageLayer(r, c, latMin, latMax, lonMin, lonMax, step, payload))
                }

                val summary = layers.joinToString { "${it.rows}x${it.cols}@${it.step}" }
                Log.i("TimetableManager", "Loaded coverage.bin v3: $stationCount stations, layers=[$summary]")
            }
        } catch (e: Exception) {
            Log.e("TimetableManager", "Failed to load coverage.bin", e)
            layers.clear()
        }
    }

    private fun queryCoverageAt(lat: Double, lon: Double): List<Pair<CoverageStation, Int>> {
        val layer = layers.firstOrNull {
            lat in it.latMin..<it.latMax && lon in it.lonMin..<it.lonMax
        } ?: return emptyList()

        val r = floor((layer.latMax - lat) / layer.step).toInt().coerceIn(0, layer.rows - 1)
        val c = floor((lon - layer.lonMin) / layer.step).toInt().coerceIn(0, layer.cols - 1)
        val baseOffset = ((r * layer.cols) + c) * maxK * 3
        val data = layer.data

        val results = mutableListOf<Pair<CoverageStation, Int>>()
        for (k in 0 until maxK) {
            val pos = baseOffset + k * 3
            val id = (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8)
            val score = data[pos + 2].toInt() and 0xFF
            if (score == 0) break
            if (id < covStations.size) {
                results.add(covStations[id] to score)
            }
        }
        return results
    }

    private fun loadCsvData() {
        try {
            context.assets.open("Radio_Sys_cleaned.csv").use { inputStream ->
                val reader = BufferedReader(InputStreamReader(inputStream, "UTF-8"))
                reader.readLine()
                var line: String? = reader.readLine()
                val pattern = Pattern.compile("([\\d.]+)\\(([^)]+)\\)")
                while (line != null) {
                    val parts = parseCsvLine(line)
                    if (parts.size >= 7) {
                        val freqRaw = parts[4]
                        val lat = parts[5].toDoubleOrNull() ?: 0.0
                        val lon = parts[6].toDoubleOrNull() ?: 0.0
                        val powerKw = parts[1].toDoubleOrNull() ?: 0.0

                        val matcher = pattern.matcher(freqRaw)
                        while (matcher.find()) {
                            val freq = matcher.group(1)?.toDoubleOrNull() ?: continue
                            val name = matcher.group(2) ?: "Unknown"
                            csvStations.add(Station(freq, name, lat, lon, powerKw))
                        }
                    }
                    line = reader.readLine()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        for (c in line) {
            when {
                c == '\"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    result.add(cur.toString().trim())
                    cur.setLength(0)
                }
                else -> cur.append(c)
            }
        }
        result.add(cur.toString().trim())
        return result
    }

    fun getStationName(freqMhz: Double, userLat: Double? = null, userLon: Double? = null): String {
        if (userLat != null && userLon != null) {
            val splatMatch = queryCoverageAt(userLat, userLon)
                .firstOrNull { abs(it.first.freq - freqMhz) < 0.05 }
            if (splatMatch != null) {
                return splatMatch.first.label
            }
        }

        val matches = csvStations.filter { abs(it.frequency - freqMhz) < 0.05 }
        if (matches.isEmpty()) return String.format(Locale.US, "%.1f", freqMhz)

        return if (userLat != null && userLon != null) {
            matches.minByOrNull { calculateDistance(userLat, userLon, it.lat, it.lon) }?.name ?: "Unknown"
        } else {
            matches.maxByOrNull { it.powerKw }?.name ?: "Unknown"
        }
    }

    fun getTopSuggestions(userLat: Double, userLon: Double): List<Station> {
        val splatHits = queryCoverageAt(userLat, userLon)
        if (splatHits.isNotEmpty()) {
            return splatHits
                .distinctBy { (it.first.freq * 100.0).roundToLong() }
                .take(6)
                .map { (st, score) ->
                    Station(
                        frequency = st.freq,
                        name = st.label,
                        lat = st.lat,
                        lon = st.lon,
                        powerKw = score.toDouble()
                    )
                }
        }

        return csvStations.sortedByDescending { station ->
            val dist = calculateDistance(userLat, userLon, station.lat, station.lon).coerceAtLeast(1.0)
            station.powerKw / (dist * dist)
        }.take(6)
    }

    private fun calculateDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }
}