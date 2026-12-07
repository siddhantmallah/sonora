package com.radioly.baselineprofile

import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PACKAGE = "com.sonora.player"

/**
 * What people do first and most: open the app, scroll Home, switch tabs, open the player and swipe its pages. The
 * profile covers the code these touch; the benchmarks time the same things with and without it.
 */
internal fun MacrobenchmarkScope.everydayJourney() {
    pressHome()
    startActivityAndWait()
    device.waitForIdle()
    // Library access is granted before the run (pm grant), so Home has songs.
    device.wait(Until.hasObject(By.text("Home")), 10_000)
    fling(Direction.DOWN)
    fling(Direction.UP)
    tapText("Library")
    fling(Direction.DOWN)
    tapText("Search")
    tapText("Home")
    // The mini player, when something has been played: open the full player, swipe its pages, close it.
    device.findObject(By.res("miniPlayer"))?.let {
        it.click()
        device.waitForIdle()
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(2) { device.swipe(w * 4 / 5, h / 2, w / 5, h / 2, 12); device.waitForIdle() }
        device.pressBack()
        device.waitForIdle()
    }
}

private fun MacrobenchmarkScope.tapText(text: String) {
    device.findObject(By.text(text))?.click()
    device.waitForIdle()
}

private fun MacrobenchmarkScope.fling(direction: Direction) {
    val w = device.displayWidth
    val h = device.displayHeight
    val (from, to) = if (direction == Direction.DOWN) h * 3 / 4 to h / 4 else h / 4 to h * 3 / 4
    device.swipe(w / 2, from, w / 2, to, 8)
    device.waitForIdle()
}

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test fun generate() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) { everydayJourney() }
}

/** Cold start and the everyday journey, without and with the profile (compare the two in the test output). */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun startupNoProfile() = startup(CompilationMode.None())
    @Test fun startupWithProfile() = startup(CompilationMode.Partial())
    @Test fun journeyNoProfile() = journey(CompilationMode.None())
    @Test fun journeyWithProfile() = journey(CompilationMode.Partial())

    private fun startup(mode: CompilationMode) = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(StartupTimingMetric()), compilationMode = mode,
        startupMode = StartupMode.COLD, iterations = 8,
    ) { pressHome(); startActivityAndWait() }

    private fun journey(mode: CompilationMode) = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), compilationMode = mode,
        startupMode = StartupMode.WARM, iterations = 4,
    ) { everydayJourney() }

    init { check(Build.VERSION.SDK_INT >= 28) }
}
