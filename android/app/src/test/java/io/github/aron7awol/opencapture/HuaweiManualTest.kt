// SPDX-License-Identifier: GPL-3.0-only
package io.github.aron7awol.opencapture

import io.github.aron7awol.capture.*
import org.junit.Assert.*
import org.junit.Test

class HuaweiManualTest {
    private val p30 = HuaweiManual.P30_LITE
    private val honor = HuaweiManual.HONOR_9
    private val exposure = MeteredExposure(100_000_000L, 800)

    @Test fun restrictToTestedRearCamerasAndActualRanges() {
        assertSame(p30, HuaweiManual.candidate("HUAWEI", "MAR-LX1A", 29, "3"))
        assertSame(honor, HuaweiManual.candidate("HUAWEI", "STF-L09", 28, "0"))
        assertNull(HuaweiManual.candidate("HUAWEI", "MAR-LX1A", 29, "0"))
        assertNull(HuaweiManual.candidate("HUAWEI", "MAR-LX1A", 30, "3"))
        assertNull(HuaweiManual.candidate("HUAWEI", "STF-L10", 28, "0"))
        assertNull(HuaweiManual.candidate("samsung", "STF-L09", 28, "0"))
        assertTrue(honor.supports(3968, 2976, 10f, 50..3500, 10_000L..1_000_000_000L,
            true, true, true, false, true, true, true, true, true))
        assertFalse(honor.fixedFocus)
        assertTrue(p30.fixedFocus)
        fun supported(width: Int = 3264, focus: Float = 0f, iso: IntRange = 100..1600, rear: Boolean = true,
                      bayer: Boolean = true, raw: Boolean = true, native: Boolean = false, post: Boolean = true,
                      ae: Boolean = true, af: Boolean = true, duration: Boolean = true) =
            p30.supports(width, 2448, focus, iso, 10_000L..1_000_000_000L, rear, bayer, raw, native, post,
                ae, af, duration, false)
        assertTrue(supported())
        assertFalse(supported(width = 4000))
        assertFalse(supported(focus = 10f))
        assertFalse(supported(iso = 100..6400))
        assertFalse(supported(rear = false))
        assertFalse(supported(bayer = false))
        assertFalse(supported(raw = false))
        assertFalse(supported(native = true))
        assertFalse(supported(post = false))
        assertFalse(supported(ae = false))
        assertFalse(supported(af = false))
        assertFalse(supported(duration = false))
    }

    @Test fun manualReadbackStillRequiresIndividualControlsOffAndActualValues() {
        val modes = listOf(1, 0, 0, 0, 0)
        val gains = listOf(2f, 1f, 1f, 1.5f)
        val actual = ManualStateReading(100_000_000L, 800, 0f, gains, List(9) { 0.0 },
            listOf(0, 0, 3264, 2448), modes, null, 0, 2, 1, null, requestedControlMode = 1)
        fun matches(value: ManualStateReading) = value.controlChecks(100_000_000L, 800, 0f, gains, 0f)
            .all { it["status"] == "matched" } && value.incomplete() == null
        assertTrue(matches(actual))
        assertFalse(matches(actual.copy(requestedControlMode = 0)))
        assertFalse(matches(actual.copy(focus = null)))
        assertFalse(matches(actual.copy(iso = 1600)))
        assertFalse(matches(actual.copy(exposureNs = 200_000_000L)))
        assertFalse(matches(actual.copy(gains = null)))
        for (i in modes.indices) {
            assertFalse(matches(actual.copy(modes = modes.toMutableList().also { it[i] = 1 - it[i] })))
        }
        assertNotNull(actual.difference(actual.copy(requestedControlMode = 0, modes = List(5) { 0 }), 0f))
    }

    @Test fun singleAndBurstRequestsExcludeTransitionAndHoldForTwoVerifiedStills() {
        for (count in listOf(1, 2, 6, 32)) {
            val gate = HuaweiRawSequence(count, false, 100, 1000)
            val published = mutableListOf<Int>()
            var discarded = 0
            for (index in gate.startIndex until count) {
                val n = (index - gate.startIndex + 1).toLong()
                gate.checkIdentity(100+n, 1000+n, 100+n, 1000+n, "hash$n")
                if (gate.discard(index)) {
                    discarded++
                    assertTrue(index < 0)
                    gate.discarded()
                    continue
                }
                gate.verifyPair(index, exposure, true)
                if (index < 0 || gate.readyIndices(index).isEmpty()) {
                    assertNull(gate.proof)
                    continue
                }
                assertEquals(1001L, gate.proof?.get("discardedTimestampNs"))
                assertEquals(1002L, gate.proof?.get("firstTimestampNs"))
                assertEquals(1003L, gate.proof?.get("secondTimestampNs"))
                published.addAll(gate.readyIndices(index))
            }
            assertEquals(1, discarded)
            assertEquals((0 until count).toList(), published)
        }
    }

    @Test fun onlyHealthySameSettingsStillSkipsTransition() {
        val scope = ManualCaptureScope(Any(), Any(), Any(), Any())
        val key = ManualRequestKey(100_000_000L, 800, 0f, listOf(2f, 1f, 1.5f))
        val cache = ManualCaptureCache<String>()
        fun seed(healthy: Boolean = true) {
            cache.complete(cache.begin(key, scope, true), "still", "none") { healthy }
        }
        fun next(settings: ManualRequestKey? = key, session: ManualCaptureScope = scope) =
            HuaweiRawSequence(2, cache.begin(settings, session, true).reused == "still", 5, 100)
        assertTrue(next().transition)
        seed()
        val fast = next()
        assertFalse(fast.transition)
        assertEquals(0, fast.startIndex)
        assertEquals(0..0, fast.readyIndices(0))
        for (changed in listOf(key.copy(iso = 801), key.copy(exposureNs = 200_000_000L),
                key.copy(focus = .2f), key.copy(gains = listOf(2f, 1f, 2f)), null)) {
            seed()
            assertTrue(next(changed).transition)
        }
        seed()
        assertTrue(next(session = ManualCaptureScope(scope.camera, Any(), scope.reader, scope.preview)).transition)
        seed()
        assertTrue(next(session = ManualCaptureScope(scope.camera, scope.session, Any(), scope.preview)).transition)
        seed(false)
        assertTrue(next().transition)
        for (reason in listOf("capture_cancelled", "camera_error", "background")) {
            seed()
            cache.invalidate(reason)
            assertTrue(next().transition)
        }
        val control = cache.begin(key, scope, false)
        cache.complete(control, "preview", "none")
        assertFalse(HuaweiRawSequence(0, false, 0, 0).transition)
        assertTrue(next().transition)
    }

    @Test fun staleMissingDuplicateOrUnstableProofFailsClosed() {
        fun primed() = HuaweiRawSequence(2, false, 0, 0).apply {
            checkIdentity(1, 10, 1, 10, "transition")
            discarded()
            checkIdentity(2, 20, 2, 20, "first")
            verifyPair(0, exposure, true)
        }
        for (bad in listOf<(HuaweiRawSequence) -> Unit>(
                { it.checkIdentity(2, 30, 2, 30, "second") },
                { it.checkIdentity(3, 20, 3, 20, "second") },
                { it.checkIdentity(3, 30, 3, 31, "second") },
                { it.checkIdentity(3, 30, null, 30, "second") },
                { it.checkIdentity(3, 30, 3, 30, "first") },
                { it.checkIdentity(3, 30, 3, 30, null) })) {
            val gate = primed()
            assertThrows(IllegalStateException::class.java) { bad(gate) }
            assertNull(gate.proof)
            assertThrows(IllegalStateException::class.java) { gate.readyIndices(1) }
        }
        for (other in listOf(exposure.copy(iso = 801), exposure.copy(exposureNs = 101_000_000L), exposure)) {
            val gate = primed()
            gate.checkIdentity(3, 30, 3, 30, "second")
            assertThrows(IllegalStateException::class.java) { gate.verifyPair(1, other, other != exposure) }
            assertNull(gate.proof)
        }
    }
}
