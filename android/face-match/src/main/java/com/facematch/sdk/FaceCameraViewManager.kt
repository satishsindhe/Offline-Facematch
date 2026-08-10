package com.facematch.sdk

import com.facebook.react.bridge.ReadableArray
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp

class FaceCameraViewManager : SimpleViewManager<FaceCameraView>() {
    companion object {
        const val NAME = "FaceCameraView"
        private const val START_CAMERA = 1
        private const val STOP_CAMERA = 2
        private const val CAPTURE = 3
        private const val START_LIVENESS = 4
    }

    override fun getName(): String = NAME

    override fun createViewInstance(reactContext: ThemedReactContext) = FaceCameraView(reactContext)

    @ReactProp(name = "requireLiveness", defaultBoolean = true)
    fun setRequireLiveness(view: FaceCameraView, value: Boolean) = view.setRequireLiveness(value)

    @ReactProp(name = "autoStart", defaultBoolean = false)
    fun setAutoStart(view: FaceCameraView, value: Boolean) = view.setAutoStart(value)

    @ReactProp(name = "autoCaptureOnLiveness", defaultBoolean = false)
    fun setAutoCaptureOnLiveness(view: FaceCameraView, value: Boolean) =
        view.setAutoCaptureOnLiveness(value)

    @ReactProp(name = "antiSpoofThreshold", defaultFloat = AntiSpoofHelper.DEFAULT_THRESHOLD)
    fun setAntiSpoofThreshold(view: FaceCameraView, value: Float) =
        view.setAntiSpoofThreshold(value)

    override fun getCommandsMap(): Map<String, Int> = mapOf(
        "startCamera" to START_CAMERA,
        "stopCamera" to STOP_CAMERA,
        "capture" to CAPTURE,
        "startLiveness" to START_LIVENESS
    )

    override fun receiveCommand(root: FaceCameraView, commandId: Int, args: ReadableArray?) {
        when (commandId) {
            START_CAMERA -> root.startCamera()
            STOP_CAMERA -> root.stopCamera()
            CAPTURE -> root.capture()
            START_LIVENESS -> root.startLiveness(
                args?.getArray(0)?.let { array ->
                    List(array.size()) { index -> array.getString(index) }.filterNotNull()
                }
            )
        }
    }

    override fun getExportedCustomDirectEventTypeConstants(): Map<String, Any> = mapOf(
        "topFaceState" to mapOf("registrationName" to "onFaceState"),
        "topLiveness" to mapOf("registrationName" to "onLiveness"),
        "topCapture" to mapOf("registrationName" to "onCapture"),
        "topError" to mapOf("registrationName" to "onError"),
        "topCameraState" to mapOf("registrationName" to "onCameraState")
    )

    override fun onDropViewInstance(view: FaceCameraView) {
        view.dispose()
        super.onDropViewInstance(view)
    }
}
