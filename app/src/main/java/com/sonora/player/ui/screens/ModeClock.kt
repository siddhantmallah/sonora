package com.sonora.player.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A clock you can pause. It lives outside the screen, so leaving a mode's page and coming back doesn't restart it. */
internal class ModeClock {
    private var anchor by mutableLongStateOf(0L)
    private var banked by mutableLongStateOf(0L)
    var running by mutableStateOf(false)
        private set
    val started: Boolean get() = running || banked > 0

    fun elapsed(now: Long): Long = banked + if (running) (now - anchor).coerceAtLeast(0) else 0L

    fun restart(now: Long) { banked = 0; anchor = now; running = true }

    fun stop() { banked = 0; running = false }

    fun toggle(now: Long) {
        if (running) { banked = elapsed(now); running = false } else { anchor = now; running = true }
    }

    /** Moves the clock on by [ms] (skipping to the next block). */
    fun skip(ms: Long) { banked += ms }

    /** Starts it on the first visit; one left running since long ago (yesterday's workout) starts over. True if it did. */
    fun open(now: Long, staleMs: Long): Boolean = (!started || elapsed(now) > staleMs).also { if (it) restart(now) }
}

internal object ModeClocks {
    val gym = ModeClock()
    var gymPlan by mutableIntStateOf(2)
    val office = ModeClock()
    /** When each block really began, which pausing and skipping move away from the plan. */
    val officeStarts = mutableStateMapOf<Int, Long>()

    fun end(mode: HomeMode) {
        when (mode) { HomeMode.GYM -> gym.stop(); HomeMode.OFFICE -> { office.stop(); officeStarts.clear() }; else -> Unit }
    }
}

// ------------------------------------------------------------------ Gym

internal enum class GymPhase { TIME, READY, WORK, REST, DONE }

/** Where a workout is: what's happening, how long is left of it, and which round. */
internal data class GymMoment(val phase: GymPhase, val leftMs: Long, val totalMs: Long, val round: Int) {
    /** The seconds to show: a phase opens on its full length and never shows 0. */
    val seconds: Int get() = ((leftMs + 999) / 1000).toInt()
    val fraction: Float get() = if (totalMs <= 0) 0f else (leftMs.toFloat() / totalMs).coerceIn(0f, 1f)
}

/** Work and rest in seconds, and how many rounds (0 = until you stop). */
internal data class GymPlan(val name: String, val work: Int, val rest: Int, val rounds: Int) {
    fun at(elapsedMs: Long): GymMoment {
        if (elapsedMs < READY_MS) return GymMoment(GymPhase.READY, READY_MS - elapsedMs, READY_MS, 1)
        val t = elapsedMs - READY_MS
        val w = work * 1000L
        val r = rest * 1000L
        val n = (t / (w + r)).toInt()
        val inRound = t % (w + r)
        // The last round has no rest after it: the workout is over when its work is.
        if (rounds > 0 && (n >= rounds || (n == rounds - 1 && inRound >= w))) return GymMoment(GymPhase.DONE, 0, 0, rounds)
        return if (inRound < w) GymMoment(GymPhase.WORK, w - inRound, w, n + 1) else GymMoment(GymPhase.REST, w + r - inRound, r, n + 1)
    }

    companion object {
        const val READY_MS = 5_000L
        /** Null is a plain stopwatch. */
        val all = listOf(null, GymPlan("30/30", 30, 30, 0), GymPlan("40/20", 40, 20, 0), GymPlan("45/15", 45, 15, 0), GymPlan("Tabata", 20, 10, 8))

        fun moment(plan: GymPlan?, elapsedMs: Long): GymMoment =
            plan?.at(elapsedMs) ?: GymMoment(GymPhase.TIME, elapsedMs % 60_000, 60_000, 0)
    }
}

// ------------------------------------------------------------------ Office

/** One stretch of the working day: 25 minutes of focus or a 5 minute break, starting [offsetMs] into the session. */
internal data class FocusBlock(val index: Int) {
    val focus: Boolean get() = index % 2 == 0
    val lengthMs: Long get() = if (focus) FOCUS_MS else BREAK_MS
    val offsetMs: Long get() = (index / 2) * (FOCUS_MS + BREAK_MS) + if (focus) 0L else FOCUS_MS

    companion object {
        const val FOCUS_MS = 25 * 60_000L
        const val BREAK_MS = 5 * 60_000L

        fun at(elapsedMs: Long): FocusBlock {
            val n = (elapsedMs / (FOCUS_MS + BREAK_MS)).toInt()
            return FocusBlock(n * 2 + if (elapsedMs % (FOCUS_MS + BREAK_MS) < FOCUS_MS) 0 else 1)
        }
    }
}

/** Minutes to show for [ms] left: the last minute still says 1. */
internal fun minutesLeft(ms: Long): Int = ((ms + 59_999) / 60_000).toInt()

internal fun minutesText(n: Int) = if (n == 1) "1 minute" else "$n minutes"

internal fun clockText(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

// ------------------------------------------------------------------ Sleep

/** The sleep line: the longest timer it reaches, and where it sits on the page (0 top, 1 bottom) with none set. */
internal object SleepLine {
    const val MAX_MIN = 90
    private const val OFF_AT = 0.74f
    private const val MAX_AT = 0.40f

    fun yOf(minutes: Float): Float = OFF_AT + (MAX_AT - OFF_AT) * (minutes / MAX_MIN).coerceIn(0f, 1f)

    /** The minutes after dragging [byFraction] of the page's height (down is positive) from [from], in fives. */
    fun drag(from: Float, byFraction: Float): Int {
        val m = from - byFraction / (OFF_AT - MAX_AT) * MAX_MIN
        return (Math.round(m / 5f) * 5).coerceIn(0, MAX_MIN)
    }
}
