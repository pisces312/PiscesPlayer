package com.pisces312.piscesplayer.inference

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.Gravity
import android.view.View
import android.widget.TextView

/** Brings the engine to the foreground on devices that block a cold service bind. */
class InferenceLaunchActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { finish() }
    private var replied = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            setText(R.string.engine_launching)
            val inset = (resources.displayMetrics.density * 24).toInt()
            setPadding(inset, inset, inset, inset)
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        handler.postDelayed(expire, 12_000)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || replied) return
        replied = true
        @Suppress("DEPRECATION")
        val reply = intent.getParcelableExtra<ResultReceiver>(ENGINE_LAUNCH_REPLY)
        if (reply == null) {
            finish()
            return
        }
        val dismiss = object : ResultReceiver(handler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                finish()
            }
        }
        reply.send(RESULT_OK, Bundle().apply { putParcelable(ENGINE_LAUNCH_REPLY, dismiss) })
    }

    override fun onDestroy() {
        handler.removeCallbacks(expire)
        super.onDestroy()
    }
}
