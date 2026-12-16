package space.vishwa.personalflow

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

/** Hosts the Flutter screens and answers their calls on "personalflow/native". */
class MainActivity : FlutterActivity() {
    private var pendingMic: MethodChannel.Result? = null
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "personalflow/native")
            .setMethodCallHandler { call, result ->
                try {
                    when (call.method) {
                        "status" -> result.success(status())
                        "getSettings" -> result.success(Prefs.toMap(this))
                        "saveSettings" -> {
                            (call.arguments as? Map<*, *>)?.let { Prefs.update(this, it) }
                            result.success(Prefs.toMap(this))
                        }
                        "setApiKey" -> {
                            Prefs.setApiKey(this, call.argument<String>("key"))
                            result.success(Prefs.apiKey(this) != null)
                        }
                        "testKey" -> testKey(call.argument<String>("key"), result)
                        "openAccessibilitySettings" -> {
                            openAccessibilitySettings(); result.success(null)
                        }
                        "openAppInfo" -> {
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                            )
                            result.success(null)
                        }
                        "openUrl" -> {
                            val url = call.argument<String>("url").orEmpty()
                            if (url.startsWith("https://")) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            result.success(null)
                        }
                        "requestMic" -> requestMic(result)
                        else -> result.notImplemented()
                    }
                } catch (e: Exception) {
                    result.error("native", e.message ?: "Something went wrong", null)
                }
            }
    }

    private fun status(): Map<String, Any> = mapOf(
        "serviceOn" to isServiceEnabled(),
        "serviceRunning" to (FlowAccessibilityService.instance != null),
        "mic" to (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
        "hasKey" to (Prefs.apiKey(this) != null),
        "consent" to Prefs.consent(this),
        "sdk" to Build.VERSION.SDK_INT,
    )

    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val mine = ComponentName(this, FlowAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }

    private fun openAccessibilitySettings() {
        val mine = ComponentName(this, FlowAccessibilityService::class.java).flattenToString()
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            // Highlights Personal Flow in the list on most phones.
            val args = Bundle().apply { putString(":settings:fragment_args_key", mine) }
            putExtra(":settings:fragment_args_key", mine)
            putExtra(":settings:show_fragment_args", args)
        }
        startActivity(intent)
    }

    private fun testKey(key: String?, result: MethodChannel.Result) {
        val k = key?.trim().orEmpty().ifEmpty { Prefs.apiKey(this).orEmpty() }
        if (k.isEmpty()) {
            result.success("Paste a key first.")
            return
        }
        io.execute {
            val msg = try {
                Assistant.testKey(this, k)
            } catch (e: BusyException) {
                "busy:" + (e.message ?: "Gemini is busy.")
            } catch (e: QuotaException) {
                // Google checks the key before the limit, so the key is good.
                "quota:" + (e.message ?: "Gemini usage limit reached.")
            } catch (e: FlowException) {
                e.message ?: "That key didn't work."
            } catch (e: Exception) {
                "That key didn't work."
            }
            main.post { result.success(msg) }
        }
    }

    private fun requestMic(result: MethodChannel.Result) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            result.success(true)
            return
        }
        pendingMic?.success(false)
        pendingMic = result
        val perms = if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
        requestPermissions(perms, REQ_MIC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            pendingMic?.success(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            pendingMic = null
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val REQ_MIC = 42
    }
}
