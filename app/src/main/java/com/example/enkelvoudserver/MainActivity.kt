package com.example.enkelvoudserver

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private var running = false

    private val reqPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val needed = listOf(Manifest.permission.RECORD_AUDIO)
        if (needed.all {
                grants[it] == true ||
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
            }) {
            requestProjection()
        } else {
            status.text = "RECORD_AUDIO permission denied"
        }
    }

    private val reqProjection = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startServerWithProjection(result.data!!)
        } else {
            status.text = "MediaProjection consent denied — cannot capture internal audio"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status   = findViewById(R.id.status)
        startBtn = findViewById(R.id.startBtn)
        stopBtn  = findViewById(R.id.stopBtn)

        startBtn.setOnClickListener { ensurePermsThenRequestProjection() }
        stopBtn.setOnClickListener  { stopServer() }

        updateButtons()
    }

    override fun onResume() {
        super.onResume()
        status.text = ServerService.lastStatus
    }

    private fun ensurePermsThenRequestProjection() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)

        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) requestProjection()
        else reqPerms.launch(missing.toTypedArray())
    }

    private fun requestProjection() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            status.text = "Android 10 (API 29) required for internal audio capture"
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        reqProjection.launch(mpm.createScreenCaptureIntent())
    }

    private fun startServerWithProjection(data: Intent) {
        val svc = Intent(this, ServerService::class.java)
        svc.putExtra(ServerService.EXTRA_PROJECTION_RESULT, data)
        startForegroundService(svc)
        running = true
        updateButtons()
        status.text = "Server starting (internal audio)…"
    }

    private fun stopServer() {
        stopService(Intent(this, ServerService::class.java))
        running = false
        updateButtons()
        status.text = "Stopped"
    }

    private fun updateButtons() {
        startBtn.isEnabled = !running
        stopBtn.isEnabled  = running
    }
}