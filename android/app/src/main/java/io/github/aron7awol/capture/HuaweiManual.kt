// SPDX-License-Identifier: GPL-3.0-only
package io.github.aron7awol.capture

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build

/** Two Camera2 implementations with working manual RAW but no MANUAL_SENSOR flag. */
internal enum class HuaweiManual(
    val model: String, val api: Int, val id: String, val width: Int, val height: Int,
    val maxFocus: Float, val iso: IntRange
) {
    HONOR_9("STF-L09", 28, "0", 3968, 2976, 10f, 50..3500),
    P30_LITE("MAR-LX1A", 29, "3", 3264, 2448, 0f, 100..1600);

    val fixedFocus get() = maxFocus == 0f

    fun supports(width: Int, height: Int, maxFocus: Float?, sensitivity: IntRange?, exposure: LongRange?,
                 rear: Boolean, bayer: Boolean, raw: Boolean, manualSensor: Boolean, manualPost: Boolean,
                 aeOff: Boolean, afOff: Boolean, frameDuration: Boolean, focusRequest: Boolean): Boolean =
        this.width == width && this.height == height && this.maxFocus == maxFocus &&
            sensitivity == iso && exposure == EXPOSURE && rear && bayer && raw && !manualSensor &&
            manualPost && aeOff && afOff && frameDuration && (fixedFocus || focusRequest)

    companion object {
        const val POLICY = "huawei-manual-raw-v1"
        val EXPOSURE = 10_000L..1_000_000_000L

        fun candidate(manufacturer: String, model: String, api: Int, id: String): HuaweiManual? =
            if (!manufacturer.equals("HUAWEI", ignoreCase = true)) null else
                values().firstOrNull { it.model == model && it.api == api && it.id == id }

        fun detect(id: String, c: CameraCharacteristics): HuaweiManual? {
            val profile = candidate(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT, id) ?: return null
            val size = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.RAW_SENSOR)?.singleOrNull() ?: return null
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return null
            val keys = c.availableCaptureRequestKeys
            return profile.takeIf { it.supports(size.width, size.height,
                c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
                c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { r -> r.lower..r.upper },
                c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { r -> r.lower..r.upper },
                rear = c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK,
                bayer = DngCapture.isBayer(c),
                raw = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps,
                manualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps,
                manualPost = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in caps,
                aeOff = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AE_MODE_OFF) == true,
                afOff = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AF_MODE_OFF) == true,
                frameDuration = CaptureRequest.SENSOR_FRAME_DURATION in keys,
                focusRequest = CaptureRequest.LENS_FOCUS_DISTANCE in keys) }
        }
    }
}

/** Session reuse is decided by ManualCaptureCache. A preview alone never verifies a RAW transition. */
internal class HuaweiRawSequence(count: Int, previousStill: Boolean,
                                private var lastFrame: Long, private var lastTimestamp: Long) {
    // Setup uses private tags outside the zero-based original/stream attempt space.
    val transition = count > 0 && !previousStill
    val startIndex = when {
        !transition -> 0
        count == 1 -> -2 // A separate control probe supplies the first half of the pair.
        else -> -1
    }
    fun discard(index: Int) = transition && index == startIndex
    fun readyIndices(index: Int): IntRange {
        require(index >= 0)
        if (!transition) return index..index
        if (index == startIndex + 1) return IntRange.EMPTY
        check(proof != null) { "Huawei verification pair was incomplete" }
        return if (index == startIndex + 2) 0..index else index..index
    }
    private var lastHash: String? = null
    private var transitionTimestamp = 0L
    private var firstTimestamp = 0L
    private var firstExposure: MeteredExposure? = null
    var proof: Map<String, Any>? = null
        private set

    fun checkIdentity(frame: Long, timestamp: Long, startedFrame: Long?, startedNs: Long?, hash: String?) {
        check(frame > lastFrame && timestamp > lastTimestamp && timestamp > 0 &&
            startedFrame == frame && startedNs == timestamp) { "Stale or mismatched Huawei RAW capture" }
        check(hash != null && hash != lastHash) { "Missing or repeated Huawei RAW samples" }
        lastFrame = frame
        lastTimestamp = timestamp
        lastHash = hash
    }

    /** Called only after request identity, actual manual controls and state comparison passed. */
    fun verifyPair(index: Int, exposure: MeteredExposure, timingPassed: Boolean) {
        if (!transition || proof != null) return
        check(timingPassed) { "Huawei RAW verification timing failed" }
        if (index == startIndex + 1) {
            firstTimestamp = lastTimestamp
            firstExposure = exposure
        } else {
            check(index == startIndex + 2 && exposure == firstExposure &&
                transitionTimestamp in 1 until firstTimestamp && lastTimestamp > firstTimestamp) {
                "Huawei RAW verification pair did not agree"
            }
            proof = mapOf("policy" to HuaweiManual.POLICY, "discardedTimestampNs" to transitionTimestamp,
                "firstTimestampNs" to firstTimestamp, "secondTimestampNs" to lastTimestamp,
                "exposureNs" to exposure.exposureNs, "iso" to exposure.iso)
        }
    }

    fun discarded() { transitionTimestamp = lastTimestamp }
}
