// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class TrapState { OK, DUE_SOON, OVERDUE }
data class TrapCheckStatus(val state: TrapState, val remainingHours: Double, val clockUncertain: Boolean = false) {
    // M2/D10: overdue traps render as "OVERDUE by Xh" (absolute value, never
    // a raw negative hour count) and a backwards-clock evaluation surfaces
    // "clock uncertain" alongside the status instead of silently.
    fun displayLabel(): String {
        val base = if (state == TrapState.OVERDUE) {
            "OVERDUE by ${String.format(Locale.ROOT, "%.1f", abs(remainingHours))}h"
        } else {
            "$state • ${String.format(Locale.ROOT, "%.1f", remainingHours)}h"
        }
        return if (clockUncertain) "$base • clock uncertain" else base
    }

    companion object {
        fun evaluate(pin: VaultPin, nowUtc: Long): TrapCheckStatus {
            require(pin.type == PinType.TRAP)
            return evaluate(pin.trapCheckIntervalHours ?: 24, pin.lastCheckedUtc, nowUtc)
        }

        fun evaluate(trapCheckIntervalHours: Int = 24, lastCheckedUtc: Long?, nowUtc: Long): TrapCheckStatus {
            require(trapCheckIntervalHours in 1..720 && nowUtc >= 0)
            if (lastCheckedUtc == null || lastCheckedUtc < 0 || lastCheckedUtc > nowUtc) {
                return TrapCheckStatus(TrapState.OVERDUE, 0.0, lastCheckedUtc != null)
            }
            val remaining = trapCheckIntervalHours - (nowUtc.toDouble() - lastCheckedUtc.toDouble()) / 3_600_000
            val status = when {
                remaining <= 0 -> TrapState.OVERDUE
                remaining <= min(6.0, trapCheckIntervalHours / 4.0) -> TrapState.DUE_SOON
                else -> TrapState.OK
            }
            return TrapCheckStatus(status, remaining)
        }
    }
}
