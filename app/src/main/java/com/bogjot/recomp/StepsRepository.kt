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

    /** Steps per local calendar day, inclusive, keyed by "YYYY-MM-DD". */
    suspend fun dailySteps(from: String, to: String): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        if (sdkStatus() != HealthConnectClient.SDK_AVAILABLE) return result
        try {
            val client = HealthConnectClient.getOrCreate(context)
            val start = LocalDate.parse(from).atStartOfDay()
            val end = LocalDate.parse(to).plusDays(1).atStartOfDay()
            val groups = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    timeRangeSlicer = Period.ofDays(1)
                )
            )
            for (group in groups) {
                val count = group.result[StepsRecord.COUNT_TOTAL] ?: 0L
                result[group.startTime.toLocalDate().toString()] = count
            }
        } catch (_: Exception) {
        }
        return result
    }
}
