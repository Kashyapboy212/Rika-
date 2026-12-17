package app.shilex.android.screen

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.shilex.android.Diag

/**
 * Translucent, single-purpose Activity for requesting Android's mandatory MediaProjection
 * user confirmation dialog when screen capture is triggered outside Settings/Home.
 * Never bypasses Android's consent dialog and immediately finishes after returning the result.
 */
class ScreenProjectionConsentActivity : ComponentActivity() {
    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val granted = result.resultCode == Activity.RESULT_OK && result.data != null
        Diag.i("screen: consent dialog finished (granted=$granted)")
        ScreenCaptureManager.onConsentResult(applicationContext, result.resultCode, result.data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            ScreenCaptureManager.onConsentCancelled("Screen capture is unavailable on this device.")
            finish()
            return
        }
        ScreenCaptureManager.markRequesting()
        runCatching {
            launcher.launch(manager.createScreenCaptureIntent())
        }.onFailure { err ->
            Diag.w("screen: consent launch failed (${err.javaClass.simpleName})")
            ScreenCaptureManager.onConsentCancelled("Could not open Android screen capture prompt.")
            finish()
        }
    }

    companion object {
        fun launch(context: Context) {
            val intent = Intent(context, ScreenProjectionConsentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
        }
    }
}
