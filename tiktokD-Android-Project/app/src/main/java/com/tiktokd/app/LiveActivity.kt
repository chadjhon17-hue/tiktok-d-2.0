package com.tiktokd.app

import android.Manifest
import androidx.activity.ComponentActivity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import org.json.JSONObject

class LiveActivity : ComponentActivity() {
    private var room: Room? = null
    private var roomId = ""
    private var host = false
    private var shareScreen = false
    private lateinit var status: TextView
    private lateinit var renderer: SurfaceViewRenderer
    private lateinit var titleInput: EditText
    private val permissionRequest = 8301
    private val screenCaptureRequest = 8302

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = intent.getStringExtra("mode") == "host"
        roomId = intent.getStringExtra("room_id") ?: ""
        buildUi()
        if (!host) connectAsViewer()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(18, 20, 18, 16)
        }
        status = TextView(this).apply {
            text = if (host) "Set up your live broadcast" else "Connecting to live…"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(-1, 52))
        renderer = SurfaceViewRenderer(this)
        val videoBox = FrameLayout(this)
        videoBox.addView(renderer, FrameLayout.LayoutParams(-1, -1))
        root.addView(videoBox, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (host) {
            titleInput = EditText(this).apply {
                hint = "What are you streaming?"
                setHintTextColor(0xffaaaaaa.toInt())
                setTextColor(Color.WHITE)
                setSingleLine(true)
            }
            controls.addView(titleInput, LinearLayout.LayoutParams(-1, 52))
            controls.addView(actionButton("START CAMERA LIVE") {
                shareScreen = false
                requestPublishPermissions()
            })
            controls.addView(actionButton("SHARE GAMEPLAY SCREEN") {
                shareScreen = true
                requestPublishPermissions()
            })
            val privacy = TextView(this).apply {
                text = "Screen sharing shows everything on your display. Close private apps and hide notifications before you start."
                setTextColor(0xffcccccc.toInt())
                textSize = 12f
            }
            controls.addView(privacy)
        } else {
            controls.addView(TextView(this).apply {
                text = "You are watching a live broadcast. Be respectful and do not share private information."
                setTextColor(0xffcccccc.toInt())
                textSize = 13f
            })
        }
        controls.addView(actionButton(if (host) "END LIVE" else "LEAVE LIVE") { leaveRoom() })
        root.addView(controls)
        setContentView(root)
    }

    private fun actionButton(label: String, action: () -> Unit): Button =
        Button(this).apply { text = label; setOnClickListener { action() } }

    private fun requestPublishPermissions() {
        val needed = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
            .toTypedArray()
        if (needed.isNotEmpty()) requestPermissions(needed, permissionRequest) else continuePublishSetup()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == permissionRequest) {
            if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) continuePublishSetup()
            else status.text = "Camera and microphone permission are needed to start a live."
        }
    }

    private fun continuePublishSetup() {
        if (shareScreen) {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(manager.createScreenCaptureIntent(), screenCaptureRequest)
        } else {
            connectAsHost(null)
        }
    }

    @Deprecated("Use Activity Result APIs when migrating to AndroidX Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == screenCaptureRequest) {
            if (resultCode == RESULT_OK && data != null) connectAsHost(data)
            else status.text = "Screen sharing was cancelled. No broadcast was started."
        }
    }

    private fun connectAsHost(projectionPermission: Intent?) {
        val title = titleInput.text.toString().trim()
        if (title.length < 3) {
            Toast.makeText(this, "Enter a live title with at least 3 characters.", Toast.LENGTH_LONG).show()
            return
        }
        status.text = "Preparing your live room…"
        lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { Api.startLive(title) }
                roomId = data.getString("room_id")
                connectRoom(data, true, projectionPermission)
            } catch (e: Exception) {
                status.text = "Could not start live: ${e.message}"
            }
        }
    }

    private fun connectAsViewer() {
        status.text = "Joining live broadcast…"
        lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { Api.liveToken(roomId) }
                connectRoom(data, false)
            } catch (e: Exception) {
                status.text = "Could not join live: ${e.message}"
            }
        }
    }

    private suspend fun connectRoom(data: JSONObject, publishing: Boolean, projectionPermission: Intent? = null) {
        val liveRoom = LiveKit.create(applicationContext)
        room = liveRoom
        liveRoom.initVideoRenderer(renderer)
        lifecycleScope.launch {
            liveRoom.events.collect { event: RoomEvent ->
                if (event is RoomEvent.TrackSubscribed) {
                    val track = event.track
                    if (track is VideoTrack) track.addRenderer(renderer)
                }
            }
        }
        try {
            liveRoom.connect(data.getString("server_url"), data.getString("token"))
            if (publishing) {
                liveRoom.localParticipant.setMicrophoneEnabled(true)
                if (shareScreen) {
                    val permissionData = projectionPermission
                        ?: throw IllegalStateException("Android screen-capture permission was not received.")
                    liveRoom.localParticipant.setScreenShareEnabled(true, ScreenCaptureParams(permissionData))
                } else {
                    liveRoom.localParticipant.setCameraEnabled(true)
                }
                status.text = "LIVE • ${data.optString("title")}"
            } else {
                status.text = "LIVE • ${data.optString("title")} • @${data.optString("username")}"
            }
        } catch (e: Exception) {
            status.text = "Live connection failed: ${e.message}"
        }
    }

    private fun leaveRoom() {
        room?.disconnect()
        room?.release()
        room = null
        if (host && roomId.isNotEmpty()) {
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { Api.endLive(roomId) }
                } finally {
                    finish()
                }
            }
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        room?.disconnect()
        room?.release()
        super.onDestroy()
    }
}
