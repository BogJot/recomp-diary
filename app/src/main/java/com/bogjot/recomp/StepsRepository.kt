package com.bogjot.recomp

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.LocalDate
import java.time.Period

/** Reads daily step totals from Health Connect. */
class StepsRepository(private val context: Context) {

    companion object {
        val PERMISSIONS: Set<String> = setOf(HealthPermission.getReadPermission(StepsRecord::class))

        /** Days per Health Connect request. */
        private const val CHUNK_DAYS = 92L

        /** The charts never need more than about three years at once. */
        private const val MAX_DAYS = 1100L
    }

    private fun sdkStatus(): Int = try {
        HealthConnectClient.getSdkStatus(context)
    } catch (_: Exception) {
        HealthConnectClient.SDK_UNAVAILABLE
    }

    /** "unavailable", "install" (Health Connect app missing or outdated), "denied" or "granted". */
    suspend fun status(): String = when (sdkStatus()) {
        HealthConnectClient.SDK_AVAILABLE -> try {
            val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
            if (granted.containsAll(PERMISSIONS)) "granted" else "denied"
        } catch (_: Exception) {
            "denied"
        }
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "install"
        else -> "unavailable"
    }

    /**
     * Steps per local calendar day, inclusive, keyed by "YYYY-MM-DD".
     * Long ranges (the year chart) are read in chunks, so one failing chunk does not lose the rest.
     */
    suspend fun dailySteps(from: String, to: String): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        if (sdkStatus() != HealthConnectClient.SDK_AVAILABLE) return result
        val client = try {
            HealthConnectClient.getOrCreate(context)
        } catch (_: Exception) {
            return result
        }
        val last = try {
            LocalDate.parse(to)
        } catch (_: Exception) {
            return result
        }
        val requested = try {
            LocalDate.parse(from)
        } catch (_: Exception) {
            return result
        }
        val earliest = last.minusDays(MAX_DAYS - 1)
        val first = if (requested.isBefore(earliest)) earliest else requested
        // Newest chunk first: the days people look at most arrive even if older history is refused.
        var chunkEnd = last
        while (!chunkEnd.isBefore(first)) {
            val candidate = chunkEnd.minusDays(CHUNK_DAYS - 1)
            val chunkStart = if (candidate.isBefore(first)) first else candidate
            try {
                val groups = client.aggregateGroupByPeriod(
                    AggregateGroupByPeriodRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(
                            chunkStart.atStartOfDay(),
                            chunkEnd.plusDays(1).atStartOfDay()
                        ),
                        timeRangeSlicer = Period.ofDays(1)
                    )
                )
                for (group in groups) {
                    val count = group.result[StepsRecord.COUNT_TOTAL] ?: 0L
                    result[group.startTime.toLocalDate().toString()] = count
                }
            } catch (_: Exception) {
            }
            chunkEnd = chunkStart.minusDays(1)
        }
        return result
    }
}
