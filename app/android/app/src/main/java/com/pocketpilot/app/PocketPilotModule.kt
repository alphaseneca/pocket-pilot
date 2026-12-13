// Bridge between the React Native UI and the native Engine.
package com.pocketpilot.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.react.uimanager.ViewManager
import com.pocketpilot.app.core.Engine
import org.json.JSONObject

class PocketPilotModule(private val rc: ReactApplicationContext) : ReactContextBaseJavaModule(rc) {
    private val engine = Engine.get(rc)
    private val listener: () -> Unit = {
        if (rc.hasActiveReactInstance()) {
            rc.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                .emit("PocketPilotState", engine.stateJson())
        }
    }

    init {
        engine.addListener(listener)
    }

    override fun getName() = "PocketPilot"

    override fun invalidate() {
        engine.removeListener(listener)
        super.invalidate()
    }

    @ReactMethod fun addListener(eventName: String) {}
    @ReactMethod fun removeListeners(count: Double) {}

    @ReactMethod
    fun getState(p: Promise) { p.resolve(engine.stateJson()) }

    /** Call after Bluetooth permissions are granted. */
    @ReactMethod
    fun startLink() {
        KeepAliveService.start(rc)
        if (KeepAliveService.hasBluetoothPermission(rc)) engine.startLink()
    }

    @ReactMethod fun repair() { engine.link.repair() }
    @ReactMethod fun setApiKey(key: String) { engine.setApiKey(key) }
    @ReactMethod fun setGeminiKey(key: String) { engine.setGeminiKey(key) }
    @ReactMethod fun setProvider(p: String) { engine.setProvider(p) }
    @ReactMethod fun setOutputLanguage(l: String) { engine.setOutputLanguage(l) }
    @ReactMethod fun setInstructions(houseRules: String, custom: String, useCustom: Boolean) {
        engine.setInstructions(houseRules, custom, useCustom)
    }
    @ReactMethod fun resetInstructions() { engine.resetInstructions() }
    @ReactMethod fun connectNotion(token: String, root: String) { engine.connectNotion(token, root) }
    @ReactMethod fun disconnectNotion() { engine.disconnectNotion() }
    @ReactMethod fun startRecording() { com.pocketpilot.app.RecordService.send(reactApplicationContext, com.pocketpilot.app.RecordService.START) }
    @ReactMethod fun stopRecording() { com.pocketpilot.app.RecordService.send(reactApplicationContext, com.pocketpilot.app.RecordService.STOP) }
    @ReactMethod fun discardRecording() { com.pocketpilot.app.RecordService.send(reactApplicationContext, com.pocketpilot.app.RecordService.DISCARD) }
    @ReactMethod fun syncNow() { engine.requestSync(forcePull = true) }
    @ReactMethod fun setSpeechModel(id: String) { engine.setSpeechModel(id) }
    @ReactMethod fun downloadModel() { engine.transcriber.download() }
    @ReactMethod fun retry(id: String) { engine.retry(id) }
    @ReactMethod fun deleteNote(id: String) { engine.deleteNote(id) }
    @ReactMethod fun moveNote(id: String, placeId: String?) { engine.moveNote(id, placeId) }
    @ReactMethod fun acceptSuggestion(id: String) { engine.acceptSuggestion(id) }
    @ReactMethod fun createSuggestedProject(id: String) { engine.createSuggestedProject(id) }
    @ReactMethod fun archiveNote(id: String, archived: Boolean) { engine.archiveNote(id, archived) }
    @ReactMethod fun renameNote(id: String, title: String) { engine.renameNote(id, title) }
    @ReactMethod fun setTaskStatus(id: String, status: String) { engine.setTaskStatus(id, status) }

    @ReactMethod
    fun saveItem(json: String, p: Promise) {
        try {
            p.resolve(engine.saveItem(JSONObject(json)))
        } catch (e: Exception) {
            p.reject("save", e.message, e)
        }
    }

    @ReactMethod fun getLogs(noteId: String?, p: Promise) { background(p) { engine.logList(noteId) } }
    @ReactMethod fun getLogEntry(id: String, p: Promise) { background(p) { engine.logEntry(id) } }
    @ReactMethod fun rerun(noteId: String, p: Promise) { background(p) { engine.rerun(noteId) } }
    @ReactMethod fun applyRerun(noteId: String) { engine.applyRerun(noteId) }
    @ReactMethod fun discardRerun(noteId: String) { engine.discardRerun(noteId) }
    @ReactMethod fun exportLog(p: Promise) { background(p) { engine.exportLog() } }

    /** Runs slow work (files, network) off the bridge thread. */
    private fun background(p: Promise, work: () -> String) {
        Thread {
            try {
                p.resolve(work())
            } catch (e: Exception) {
                p.reject("error", e.message ?: e.toString(), e)
            }
        }.start()
    }

    @ReactMethod
    fun isIgnoringBatteryOptimizations(p: Promise) {
        val pm = rc.getSystemService(PowerManager::class.java)
        p.resolve(pm.isIgnoringBatteryOptimizations(rc.packageName))
    }

    @SuppressLint("BatteryLife")
    @ReactMethod
    fun requestIgnoreBatteryOptimizations() {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${rc.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            rc.startActivity(i)
        } catch (_: Exception) {
        }
    }
}

class PocketPilotPackage : ReactPackage {
    override fun createNativeModules(rc: ReactApplicationContext): List<NativeModule> = listOf(PocketPilotModule(rc))
    override fun createViewManagers(rc: ReactApplicationContext): List<ViewManager<*, *>> = emptyList()
}
