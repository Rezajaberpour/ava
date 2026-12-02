package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.ai.configureAppCheck
import com.example.overlay.FloatingAvaOverlayService

/**
 * Lightweight transparent Activity used only when the user taps the floating button
 * or Overline Live Captions and MediaProjection permission needs to be granted or renewed by the OS.
 */
class ScreenCapturePermissionActivity : ComponentActivity() {

    private var readAfterGrant = true
    private var startLiveCaptionsAfterGrant = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            if (startLiveCaptionsAfterGrant) {
                FloatingAvaOverlayService.startLiveCaptionsWithProjection(
                    context = applicationContext,
                    resultCode = result.resultCode,
                    projectionData = data,
                )
            } else {
                FloatingAvaOverlayService.startWithProjection(
                    context = applicationContext,
                    resultCode = result.resultCode,
                    projectionData = data,
                    readImmediately = readAfterGrant,
                )
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        readAfterGrant = intent?.getBooleanExtra(EXTRA_READ_AFTER_GRANT, true) ?: true
        startLiveCaptionsAfterGrant =
            intent?.getBooleanExtra(EXTRA_START_LIVE_CAPTIONS, false) ?: false

        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager == null) {
            finish()
            return
        }
        captureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    companion object {
        const val EXTRA_READ_AFTER_GRANT = "extra_read_after_grant"
        const val EXTRA_START_LIVE_CAPTIONS = "extra_start_live_captions"

        fun createIntent(
            context: Context,
            readAfterGrant: Boolean = true,
            startLiveCaptions: Boolean = false,
        ): Intent {
            return Intent(context, ScreenCapturePermissionActivity::class.java).apply {
                putExtra(EXTRA_READ_AFTER_GRANT, readAfterGrant)
                putExtra(EXTRA_START_LIVE_CAPTIONS, startLiveCaptions)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
