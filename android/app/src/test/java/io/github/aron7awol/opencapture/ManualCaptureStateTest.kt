// SPDX-License-Identifier: GPL-3.0-only
package io.github.aron7awol.opencapture

import io.github.aron7awol.capture.*
import org.junit.Assert.*
import org.junit.Test

class ManualCaptureStateTest {
    @Test fun meteredIsoIsBoundedBeforeManualLock() {
        val shutter = 83_490L..176_037_266L
        val iso = 12..3200
        assertEquals(MeteredExposure(90_321_569, 3200),
            MeteredExposure(39_965_296, 7232).forManualLock(iso, shutter))
        assertEquals(MeteredExposure(shutter.last, 3200),
            MeteredExposure(150_000_000, 7232).forManualLock(iso, shutter))
        assertEquals(MeteredExposure(shutter.first, 12),
            MeteredExposure(100_000, 6).forManualLock(iso, shutter))
        val normal = MeteredExposure(39_965_296, 1592)
        assertEquals(normal, normal.forManualLock(iso, shutter))
    }

    @Test fun previewIsoEarlyExitRequiresSustainedIdenticalIsoOnlyFailures() {
        val tracker = PreviewIsoMismatch()
        fun observe(ms: Long, iso: Int = 6368, settled: Boolean = true,
                    status: String = "mismatch", focus: String = "matched") =
            tracker.persistent(ms * 1_000_000L, settled, listOf(
                mapOf("field" to "iso", "actual" to iso, "status" to status),
                mapOf("field" to "focusDiopters", "status" to focus)))
        assertNull(observe(0, settled = false))
        assertNull(observe(1000))
        assertNull(observe(1100))
        assertNull(observe(1200))
        assertNull(observe(1300))
        assertNull(observe(1600, focus = "mismatch"))
        assertEquals(0, tracker.count)
        assertNull(observe(1700))
        assertNull(observe(1800, status = "matched"))
        assertEquals(0, tracker.count)
        assertNull(observe(1900, status = "missing"))
        assertNull(observe(2000, iso = 6369))
        assertNull(observe(2100))
        assertNull(observe(2400))
        assertNull(observe(2700))
        assertEquals(6368, observe(2800))
        assertEquals(4, tracker.count)
    }

    @Test fun captureWaitBudgetsAccountForExposurePreviewAndQueueDepth() {
        assertEquals(45L, CaptureWaitPolicy.seconds(100_000_000, 100_000_000, 8))
        assertEquals(47L, CaptureWaitPolicy.seconds(30_000_000_000, 200_000_000, 8))
        assertEquals(285L, CaptureWaitPolicy.seconds(30_000_000_000, 30_000_000_000, 8))
        assertEquals(375L, CaptureWaitPolicy.seconds(30_000_000_000, 30_000_000_000, 8, 4))
        assertEquals(45L, CaptureWaitPolicy.seconds(30_000_000_000))
        assertEquals(286L, CaptureWaitPolicy.seconds(30_000_000_000, 30_000_000_000, 8, settleMs = 750))
        assertEquals(106L, CaptureWaitPolicy.seconds(200_000_000, 30_000_000_000, 3, settleMs = 750))
        assertEquals(600L, CaptureWaitPolicy.seconds(Long.MAX_VALUE, Long.MAX_VALUE, 8, Int.MAX_VALUE, Long.MAX_VALUE))
        for (depth in listOf(null, 0, -1, 255)) assertEquals(8, CaptureWaitPolicy.pipelineDepth(depth))
    }

    @Test fun ignoredCallbacksCannotRenewStageDeadline() {
        var now = 0L
        val deadline = CaptureDeadline(45, now)
        repeat(44) {
            now += 1_000_000_000L
            assertEquals("unrelated preview", deadline.await({}, { "unrelated preview" }, { now }))
        }
        now = 45_000_000_000L
        assertThrows(java.util.concurrent.TimeoutException::class.java) {
            deadline.await<String>({}, { fail("Expired stage must not poll"); "late" }, { now })
        }
    }

    @Test fun imageAndResultShareOneDeadlineAndLateImagesAreClosed() {
        var now = 0L
        var discarded = 0
        val deadline = CaptureDeadline(47, now)
        now = 40_000_000_000L
        assertEquals("image", deadline.await({}, { "image" }, { now }))
        assertEquals(7_000_000_000L, deadline.remainingNs(now))
        now = 46_950_000_000L
        assertThrows(java.util.concurrent.TimeoutException::class.java) {
            deadline.await<String>({}, { wait -> assertEquals(50_000_000L, wait); now += wait; "late result" },
                { now }, { discarded++ })
        }
        assertEquals(1, discarded)
    }

    @Test fun cameraErrorAndCancellationBeatLongWaitAndReleaseAcquiredImage() {
        val deadline = CaptureDeadline(375, 0)
        val original = IllegalStateException("camera_error")
        val error = assertThrows(IllegalStateException::class.java) {
            deadline.await<String>({ throw original }, { fail("Camera error must not wait"); "image" }, { 0 })
        }
        assertSame(original, error)
        var cancelled = false
        var discarded = false
        assertThrows(InterruptedException::class.java) {
            deadline.await<String>({ if (cancelled) throw InterruptedException("cancelled") },
                { wait -> assertEquals(100_000_000L, wait); cancelled = true; "image" }, { 0 }, { discarded = true })
        }
        assertTrue(discarded)
    }
    @Test fun queuedStillsNeverExceedTheOwnedRawBuffers() {
        assertEquals(1, QueuedStills.window(false, 4))
        assertEquals(4, QueuedStills.window(true, 4))
        assertEquals(4, QueuedStills.window(true, 8))
        assertEquals(2, QueuedStills.window(true, 2))
        assertEquals(1, QueuedStills.window(true, 1))
        assertEquals(1, QueuedStills.window(true, 0))
    }
    @Test fun shortPreviewCapNeverChangesTheRequestedStillOrValidationBounds() {
        assertEquals(200_000_000L, ShortPreviewExposure.exposure(5_000_000_000L,true))
        assertEquals(50_000_000L, ShortPreviewExposure.exposure(50_000_000L,true))
        assertEquals(5_000_000_000L, ShortPreviewExposure.exposure(5_000_000_000L,false))
        val request=OpenCaptureProtocol.localRequest(2,5000.0,1000.0,null).put("captureScheduling","sequential-short-preview")
        assertEquals(5_000_000_000L,OpenCaptureProtocol.request(request).exposureNs)
        assertTrue(OpenCaptureProtocol.keepPreviewRunning(request))
        assertTrue(OpenCaptureProtocol.shortPreviewExposure(request))
        assertFalse(OpenCaptureProtocol.overlap(request,false,true))
        val actual=actual().copy(exposureNs=200_000_000,iso=1000)
        assertEquals("mismatch",actual.controlChecks(5_000_000_000,1000,1f,listOf(2f,1f,1f,1.5f),10f)
            .single { it["field"]=="exposureNs" }["status"])
    }
    @Test fun longExposureSetupCannotUseQueuedOrShortPreviewAsFullReadback() {
        val gate = CaptureCallbackGate()
        val autoTag = gate.tag()
        val shortTag = gate.tag()
        val fullTag = gate.tag()
        val longNs = 7_048_386_114L // Failed Xiaomi setup request.
        val full = actual().copy(exposureNs = longNs, iso = 3200)
        val short = full.copy(exposureNs = ShortPreviewExposure.exposure(longNs, true))
        fun accepted(tag: Any?, reading: ManualStateReading): Boolean = gate.matches(tag, fullTag) &&
            reading.controlChecks(longNs, 3200, 1f, listOf(2f,1f,1f,1.5f), 10f)
                .all { it["status"] == "matched" }
        // Eight queued callbacks must not complete the controls-only operation,
        // even when an older request reports the desired exposure.
        repeat(8) { assertFalse(accepted(autoTag, full.copy(modes = listOf(1,0,0,0,0)))) }
        assertFalse(accepted(shortTag, short))
        assertFalse(accepted(fullTag, short))
        assertFalse(accepted(CaptureCallbackGate().tag(), full))
        assertTrue(accepted(fullTag, full))
        gate.end()
        assertFalse(accepted(fullTag, full))
    }

    @Test fun shortToFullSetupReadbackAllowsOnlyTheRequestedExposureChange() {
        val longNs = 7_076_803_008L
        val short = actual().copy(exposureNs = 200_000_000L)
        val expected = short.copy(exposureNs = longNs)
        assertNull(expected.difference(expected, 10f))
        assertEquals("exposure_changed", expected.difference(short, 10f))
        assertEquals("exposure_changed", expected.difference(expected.copy(exposureNs = longNs * 9 / 10), 10f))
        assertEquals("iso_changed", expected.difference(expected.copy(iso = 100), 10f))
        assertEquals("crop_changed", expected.difference(expected.copy(crop = listOf(0,0,900,800)), 10f))
        assertEquals("transform_changed", expected.difference(expected.copy(transform = List(9) { .1 }), 10f))
        assertEquals("controls_not_manual", expected.difference(expected.copy(modes = listOf(1,0,0,0,0)), 10f))
        assertEquals("physical_camera_changed", expected.difference(expected.copy(physicalCamera = "different"), 10f))
        // Stored preview evidence still describes the actual short exposure.
        assertEquals(200_000_000L, short.exposureNs)
    }

    private fun key(exposure: Long? = 4_290_200_432, iso: Int? = 5331, focus: Float? = .2f,
                    gains: FloatArray? = floatArrayOf(2f, 1f, 1.5f)) = ManualRequestKey.from(exposure, iso, focus, gains)
    private val scope = ManualCaptureScope(Any(), Any(), Any(), Any())
    private val cache = ManualCaptureCache<String>()
    private fun seed() = cache.begin(key(), scope, true).also { assertNull(it.reused); cache.complete(it, "actual still #42", "none") }
    private fun actual() = ManualStateReading(4_290_200_432, 5331, 1f, listOf(2f,1f,1f,1.5f),
        listOf(1.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0,1.0), listOf(0,0,4080,3072),
        listOf(0,0,0,0,0), 0,0,2,1,"wide")

    private fun checks(value: ManualStateReading) = value.controlChecks(
        1_000_000_000, 1000, 1f, listOf(2f,1f,1f,1.5f), 10f)

    @Test fun controlDiagnosticsExposeAllFailuresAndMissingModes() {
        val values = checks(actual().copy(exposureNs=null, iso=1200, focus=2f,
            gains=listOf(3f,1f,2f,1.5f), modes=listOf(1,null,0,1,0))).associateBy { it["field"] }
        assertEquals(11, values.size)
        assertEquals("missing", values["exposureNs"]!!["status"])
        assertEquals("missing", values["aeMode"]!!["actual"])
        for (field in listOf("iso", "focusDiopters", "controlMode", "awbMode", "whiteBalance.red", "whiteBalance.greenOdd"))
            assertEquals(field, "mismatch", values[field]!!["status"])
        assertEquals("matched", values["afMode"]!!["status"])
        assertEquals(1000, values["iso"]!!["expected"])
        assertEquals(1200, values["iso"]!!["actual"])
        assertEquals(50.0, values["iso"]!!["tolerance"])
    }

    @Test fun diagnosticsRetainExistingAcceptanceBounds() {
        val baseline = actual().copy(exposureNs=1_000_000_000, iso=1000)
        assertTrue(checks(baseline.copy(exposureNs=1_030_000_000,iso=1050,focus=1.19f,
            gains=listOf(2.09f,1.09f,1.09f,1.59f))).all { it["status"] == "matched" })
        for (value in listOf(baseline.copy(exposureNs=1_030_000_001), baseline.copy(iso=1051),
            baseline.copy(focus=1.21f), baseline.copy(gains=listOf(2.11f,1f,1f,1.5f))))
            assertTrue(checks(value).any { it["status"] == "mismatch" })
        val floor = baseline.copy(exposureNs=110_000,iso=2,focus=0f)
            .controlChecks(100_000,1,0f,baseline.gains!!,0f)
        assertTrue(floor.all { it["status"] == "matched" })
    }

    @Test fun samsungLikeReadbackDoesNotSilentlyClampOrHideExpectedIso() {
        val result = actual().copy(iso=6368).controlChecks(4_290_200_432,6945,1f,
            listOf(2f,1f,1f,1.5f),10f).single { it["field"] == "iso" }
        assertEquals(6945,result["expected"])
        assertEquals(6368,result["actual"])
        assertEquals("mismatch",result["status"])
    }

    @Test fun missingReadbackAndReferenceAreSerializableWithoutPhotos() {
        val value = actual().copy(exposureNs=null, gains=null, transform=null, crop=null,
            modes=emptyList(), physicalCamera=null)
        val json = org.json.JSONObject(mapOf("actual" to value.diagnosticFields(), "checks" to checks(value)))
        val copy = org.json.JSONObject(json.toString())
        assertEquals("missing",copy.getJSONObject("actual").getString("exposureNs"))
        assertEquals(11,copy.getJSONArray("checks").length())
        assertEquals("missing",copy.getJSONObject("actual").getString("colorTransformMatrix"))
    }

    @Test fun firstUseNeedsVerificationButIdenticalManualBurstReusesIt() {
        assertEquals("no_verified_still", seed().reason)
        val next = cache.begin(key(), scope, true)
        assertEquals("actual still #42", next.reused)
        assertEquals("verified_identical_manual", next.reason)
    }
    @Test fun changingAnyExplicitControlRequiresSetup() {
        for (changed in listOf(key(exposure=4_290_200_433), key(iso=5332), key(focus=.21f),
            key(gains=floatArrayOf(2f,1f,1.6f)))) {
            seed()
            val next = cache.begin(changed, scope, true)
            assertNull(next.reused); assertEquals("settings_changed", next.reason)
        }
    }
    @Test fun exposureAndIsoChangesRetainColorSourceButNeverSkipReadback() {
        for (capture in listOf(true, false)) {
            for (changed in listOf(key(exposure=1_000_000_000), key(iso=100), key(exposure=1_000_000_000,iso=100))) {
                seed()
                val next = cache.begin(changed, scope, capture)
                assertNull(next.reused)
                assertEquals("actual still #42", next.exposureSource)
                assertEquals(if (capture) "settings_changed" else "fresh_controls_readback_required", next.reason)
            }
        }
    }
    @Test fun retainedColorNeverCrossesFocusWhiteBalanceAutomaticOrScopeChanges() {
        val changes = listOf(key(exposure=1,focus=.3f), key(exposure=1,gains=floatArrayOf(3f,1f,2f)),
            key(exposure=null), key(iso=null), key(focus=null), key(gains=null), key())
        for (changed in changes) {
            seed(); assertNull(cache.begin(changed,scope,true).exposureSource)
        }
        for (changedScope in listOf(
            ManualCaptureScope(Any(),scope.session,scope.reader,scope.preview),
            ManualCaptureScope(scope.camera,Any(),scope.reader,scope.preview),
            ManualCaptureScope(scope.camera,scope.session,Any(),scope.preview),
            ManualCaptureScope(scope.camera,scope.session,scope.reader,Any()))) {
            seed(); assertNull(cache.begin(key(iso=100),changedScope,true).exposureSource)
        }
    }
    @Test fun failedCancelledOrInvalidatedWorkCannotSupplyRetainedColor() {
        seed(); cache.invalidate("capture_error")
        assertNull(cache.begin(key(iso=100),scope,true).exposureSource)
        var cancelled = false
        val source = cache.begin(key(),scope,true)
        cache.complete(source,"still","none") { !cancelled }
        cancelled = true
        assertNull(cache.begin(key(iso=100),scope,true).exposureSource)
        seed(); val changed = cache.begin(key(iso=100),scope,true)
        assertNotNull(changed.exposureSource)
        cache.complete(changed,null,"readback_failed")
        assertNull(cache.begin(key(iso=200),scope,true).exposureSource)
    }
    @Test fun changedExposureReadbackStillChecksColorGeometryAndLens() {
        val reference = actual().copy(exposureNs=1_000_000_000,iso=100)
        assertNull(reference.difference(reference.copy(exposureNs=999_990_000,iso=99),10f))
        assertEquals("transform_changed",reference.difference(reference.copy(transform=List(9){1.0}),10f))
        assertEquals("physical_camera_changed",reference.difference(reference.copy(physicalCamera="other"),10f))
        assertEquals("wb_changed",reference.difference(reference.copy(gains=listOf(3f,1f,1f,2f)),10f))
        assertEquals("crop_changed",reference.difference(reference.copy(crop=listOf(0,0,4000,3000)),10f))
    }
    @Test fun automaticOrPartiallySpecifiedRequestsCannotReuseOrSeedManualState() {
        for (automatic in listOf(key(exposure=null),key(iso=null),key(focus=null),key(gains=null))) {
            seed(); val next = cache.begin(automatic,scope,true)
            assertEquals("automatic_or_partial_request",next.reason); assertNull(next.reused)
            cache.complete(next,"automatic reading","automatic_or_partial_request")
            assertNull(cache.begin(key(),scope,true).reused)
        }
    }
    @Test fun keyRejectsMalformedValuesAndDoesNotAliasMutableGains() {
        assertNull(key(gains=floatArrayOf(1f, Float.NaN,1f))); assertNull(key(focus=Float.NaN))
        assertNull(key(gains=floatArrayOf(1f))); assertNull(key(exposure=0)); assertNull(key(iso=0))
        val gains=floatArrayOf(2f,1f,1.5f); val frozen=key(gains=gains); gains[0]=4f
        assertEquals(key(),frozen)
    }
    @Test fun applyControlsAlwaysRequiresANewReadback() {
        seed(); val controls = cache.begin(key(),scope,false)
        assertNull(controls.reused); assertEquals("fresh_controls_readback_required",controls.reason)
    }
    @Test fun completedControlsReadbackCanSeedNextIdenticalCaptureButNotAnotherReadback() {
        val controls = cache.begin(key(),scope,false)
        assertNull(controls.reused)
        assertTrue(cache.complete(controls,"actual manual preview #42","none"))
        val capture = cache.begin(key(),scope,true)
        assertEquals("actual manual preview #42",capture.reused)
        cache.complete(capture,"actual still #43","none")
        val again = cache.begin(key(),scope,false)
        assertNull(again.reused)
        assertEquals("fresh_controls_readback_required",again.reason)
    }
    @Test fun eachCameraSessionReaderAndPreviewIdentityInvalidates() {
        for ((changed,reason) in listOf(
            ManualCaptureScope(Any(),scope.session,scope.reader,scope.preview) to "camera_changed",
            ManualCaptureScope(scope.camera,Any(),scope.reader,scope.preview) to "session_changed",
            ManualCaptureScope(scope.camera,scope.session,Any(),scope.preview) to "reader_changed",
            ManualCaptureScope(scope.camera,scope.session,scope.reader,Any()) to "preview_changed")) {
            seed(); val next=cache.begin(key(),changed,true)
            assertNull(next.reused); assertEquals(reason,next.reason)
        }
    }
    @Test fun cancellationErrorsBackgroundAndLensChangesCannotBeUndoneByLateSuccess() {
        for(reason in listOf("capture_cancelled","capture_error","preview_error","camera_closed_or_backgrounded",
            "lens_changed","session_recreated","reader_changed")) {
            seed(); val inFlight=cache.begin(key(),scope,true)
            cache.invalidate(reason)
            assertFalse(cache.complete(inFlight,"late old still","none"))
            val retry=cache.begin(key(),scope,true)
            assertNull(retry.reused); assertEquals(reason,retry.reason)
            assertTrue(cache.complete(retry,"fresh still","none"))
            assertEquals("fresh still",cache.begin(key(),scope,true).reused)
        }
    }
    @Test fun newerCaptureCannotInheritAnUnfinishedOrFailedCapture() {
        seed(); val old=cache.begin(key(),scope,true); val newer=cache.begin(key(),scope,true)
        assertNull(newer.reused); assertFalse(cache.complete(old,"stale","none"))
        cache.complete(newer,null,"timing_not_verified")
        assertEquals("timing_not_verified",cache.begin(key(),scope,true).reason)
    }
    @Test fun cancellationAfterWriterCompletionAlsoInvalidatesTheSource() {
        var cancelled = false
        val ticket=cache.begin(key(),scope,true)
        cache.complete(ticket,"completed still","none") { !cancelled }
        cancelled = true // Session cancellation can happen after the camera writer has drained.
        val next=cache.begin(key(),scope,true)
        assertNull(next.reused); assertEquals("source_capture_cancelled",next.reason)
    }
    @Test fun actualMetadataChecksKeepExistingTolerances() {
        val value=actual()
        assertNull(value.difference(value.copy(iso=5333,exposureNs=4_290_200_000,focus=1.001f),10f))
        assertEquals("exposure_changed",value.difference(value.copy(exposureNs=1),10f))
        assertEquals("iso_changed",value.difference(value.copy(iso=100),10f))
        assertEquals("focus_changed",value.difference(value.copy(focus=2f),10f))
        assertEquals("wb_changed",value.difference(value.copy(gains=listOf(2f,1f,2f,1.5f)),10f))
    }
    @Test fun transformCropStabilizationProcessingAndPhysicalLensMustStayVerified() {
        val value=actual()
        val changes=listOf(value.copy(transform=List(9){1.0}) to "transform_changed",
            value.copy(crop=listOf(0,0,2040,1536)) to "crop_changed",
            value.copy(opticalStabilization=1) to "optical_stabilization_changed",
            value.copy(videoStabilization=1) to "video_stabilization_changed",
            value.copy(shadingMode=0) to "shading_mode_changed",
            value.copy(physicalCamera="tele") to "physical_camera_changed")
        for((changed,reason) in changes) assertEquals(reason,value.difference(changed,10f))
    }

    private val samsungRequestedMatrix = listOf(1.46875, -.375, -.078125,
        -.13671875, 1.390625, -.23828125, .08203125, -.4296875, 1.35546875)
    private fun samsungPreview() = actual().copy(exposureNs=100_000_000, iso=1920,
        focus=.9467119f, gains=listOf(1.484375f,1f,1f,1.7861328f),
        crop=listOf(0,0,4000,3000), physicalCamera=null,
        transform=listOf(1.46875, -.37109375, -.07421875,
            -.1328125, 1.390625, -.234375, .08203125, -.42578125, 1.35546875))

    @Test fun samsungPreviewToRawTransitionAcceptsTheExactRequestedMatrix() {
        val preview = samsungPreview()
        val still = preview.copy(transform=samsungRequestedMatrix)
        assertEquals("transform_changed",preview.difference(still,10f))
        assertNull(preview.differenceForStill(still,10f,samsungRequestedMatrix,true))
        assertNull(preview.differenceForStill(preview,10f,samsungRequestedMatrix,true))
        // The immutable readbacks stay intact for diagnostics and later preview setup.
        assertEquals(-.37109375,preview.transform!![1],0.0)
        assertEquals(-.375,still.transform!![1],0.0)
    }

    @Test fun requestedMatrixFallbackNeverAppliesBetweenStills() {
        val preview = samsungPreview()
        val still = preview.copy(transform=samsungRequestedMatrix)
        assertEquals("transform_changed",preview.differenceForStill(still,10f,samsungRequestedMatrix,false))
        assertNull(still.differenceForStill(still,10f,samsungRequestedMatrix,false))
        assertEquals("transform_changed",still.differenceForStill(preview,10f,preview.transform,false))
        val changed = still.copy(transform=samsungRequestedMatrix.map { it + .00390625 })
        assertEquals("transform_changed",preview.differenceForStill(changed,10f,samsungRequestedMatrix,true))
        assertEquals("transform_changed",still.differenceForStill(changed,10f,changed.transform,false))
    }

    @Test fun requestedMatrixFallbackCannotHideAnyOtherStateMismatch() {
        val preview = samsungPreview()
        val still = preview.copy(transform=samsungRequestedMatrix)
        val changes = listOf(still.copy(exposureNs=200_000_000) to "exposure_changed",
            still.copy(iso=100) to "iso_changed", still.copy(focus=2f) to "focus_changed",
            still.copy(gains=listOf(3f,1f,1f,2f)) to "wb_changed",
            still.copy(crop=listOf(0,0,2000,1500)) to "crop_changed",
            still.copy(opticalStabilization=1) to "optical_stabilization_changed",
            still.copy(videoStabilization=1) to "video_stabilization_changed",
            still.copy(shadingMode=0) to "shading_mode_changed",
            still.copy(shadingMapMode=0) to "shading_mode_changed",
            still.copy(physicalCamera="other") to "physical_camera_changed",
            still.copy(modes=listOf(0,0,0,0,1)) to "controls_not_manual",
            still.copy(lensMoving=true) to "lens_moving")
        for ((changed, reason) in changes)
            assertEquals(reason,preview.differenceForStill(changed,10f,samsungRequestedMatrix,true))
    }

    @Test fun matrixFallbackRequiresCompleteFiniteRequestAndReadbacks() {
        val preview = samsungPreview()
        val still = preview.copy(transform=samsungRequestedMatrix)
        for (bad in listOf(null, emptyList(), List(8){1.0}, List(9){Double.NaN}, List(9){Double.POSITIVE_INFINITY})) {
            assertEquals("transform_changed",preview.differenceForStill(still,10f,bad,true))
            assertEquals("missing_transform",preview.differenceForStill(still.copy(transform=bad),10f,samsungRequestedMatrix,true))
            assertEquals("reference_missing_transform",preview.copy(transform=bad).differenceForStill(still,10f,samsungRequestedMatrix,true))
        }
    }

    @Test fun exposureChangesComparePreviewWithPreviewThenStillWithItsRequest() {
        val retainedPreview = samsungPreview()
        val previousStill = retainedPreview.copy(transform=samsungRequestedMatrix)
        val newPreview = retainedPreview.copy(exposureNs=200_000_000,iso=960)
        val newStill = newPreview.copy(transform=samsungRequestedMatrix)
        // Reusing the RAW readback for preview settling caused the reverse mismatch.
        assertEquals("transform_changed",previousStill.copy(exposureNs=200_000_000,iso=960).difference(newPreview,10f))
        assertNull(retainedPreview.copy(exposureNs=200_000_000,iso=960).difference(newPreview,10f))
        assertNull(newPreview.differenceForStill(newStill,10f,samsungRequestedMatrix,true))
        assertNull(newStill.differenceForStill(newStill,10f,samsungRequestedMatrix,false))
    }

    @Test fun missingOrNonfiniteMetadataDoesNotVerifyAndMovingLensDoesNotSeedReuse() {
        val value=actual()
        for(bad in listOf(value.copy(iso=null),value.copy(focus=Float.NaN),value.copy(gains=listOf(Float.NaN,1f,1f,1f)),
            value.copy(transform=null),value.copy(crop=null),value.copy(modes=listOf(0,1,0,0,0)),value.copy(lensMoving=true))) {
            assertNotNull(bad.incomplete()); assertNotNull(value.difference(bad,10f))
        }
    }
    @Test fun stalePreviewPartialFailureAndStillCallbacksCannotAliasCurrentRun() {
        val old=CaptureCallbackGate(); val current=CaptureCallbackGate()
        val oldStill=old.tag(0); val oldPreview=old.tag(); val still=current.tag(0); val preview=current.tag()
        assertFalse(current.accepts(oldStill)); assertFalse(current.accepts(oldPreview))
        assertFalse(current.accepts(0)); assertTrue(current.accepts(still)); assertTrue(current.accepts(preview))
        old.end(); assertFalse(old.accepts(oldStill))
        current.end(); assertFalse(current.accepts(still)); assertFalse(current.accepts(preview))
    }

    @Test fun continuousPreviewCannotEnterStillResultQueue() {
        val gate = CaptureCallbackGate()
        val preview = gate.tag(); val still = gate.tag(0)
        assertTrue(gate.queuesResult(preview)); assertTrue(gate.queuesResult(still))
        gate.beginStills()
        repeat(1000) {
            assertTrue(gate.accepts(preview)) // Lifecycle errors still belong to this operation.
            assertFalse(gate.queuesResult(preview))
        }
        assertTrue(gate.queuesResult(still))
        assertFalse(gate.queuesResult(CaptureCallbackGate().tag(0)))
        gate.end()
        assertFalse(gate.queuesResult(still)); assertFalse(gate.queuesResult(preview))
    }
}
