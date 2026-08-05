package com.example.androjoy

import android.content.Context
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.ToggleButton
import androidx.activity.ComponentActivity
import java.io.PrintWriter
import java.net.Socket
import kotlin.math.hypot

class MainActivity : ComponentActivity() {

    private lateinit var etServerIp: EditText
    private lateinit var btnConnectWifi: Button
    private lateinit var btnThrottleCentering: ToggleButton
    private lateinit var tvStatus: TextView
    private lateinit var leftStickContainer: RelativeLayout
    private lateinit var rightStickContainer: RelativeLayout
    private lateinit var thumbLeft: ImageView
    private lateinit var thumbRight: ImageView

    private var socket: Socket? = null
    private var outputWriter: PrintWriter? = null
    private var isConnected = false
    private var shouldReconnect = false
    private var targetIp = ""
    private var targetPort = 0

    // AETR Axis values (Range: 0 to 32767 for vJoy)
    private var throttle = 0      // Left Stick Y (Up/Down)
    private var rudder = 16384    // Left Stick X (Left/Right, centered at 16384)
    private var elevator = 16384  // Right Stick Y (Up/Down, centered at 16384)
    private var aileron = 16384   // Right Stick X (Left/Right, centered at 16384)

    companion object {
        private const val PREFS_NAME = "AndroJoyPrefs"
        private const val KEY_LAST_IP = "last_ip_address"
        private const val KEY_THROTTLE_SPRING = "throttle_spring_state"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etServerIp = findViewById(R.id.etServerIp)
        btnConnectWifi = findViewById(R.id.btnConnectWifi)
        btnThrottleCentering = findViewById(R.id.btnThrottleCentering)
        tvStatus = findViewById(R.id.tvStatus)
        leftStickContainer = findViewById(R.id.leftStickContainer)
        rightStickContainer = findViewById(R.id.rightStickContainer)
        thumbLeft = findViewById(R.id.thumbLeft)
        thumbRight = findViewById(R.id.thumbRight)

        loadPreferences()

        btnThrottleCentering.setOnCheckedChangeListener { _, isChecked ->
            saveThrottleSpringState(isChecked)
        }

        // Handle Connect / Disconnect Toggle Button requiring explicit IP:PORT
        btnConnectWifi.setOnClickListener {
            if (isConnected) {
                shouldReconnect = false
                disconnectFromServer()
            } else {
                val input = etServerIp.text.toString().trim()
                if (input.isNotEmpty() && input.contains(":")) {
                    val parts = input.split(":")
                    targetIp = parts[0].trim()
                    targetPort = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0

                    if (targetIp.isNotEmpty() && targetPort > 0) {
                        saveLastIp(input)
                        shouldReconnect = true
                        startConnectionLoop(targetIp, targetPort)
                    } else {
                        tvStatus.text = "STATUS: INVALID PORT NUMBER"
                    }
                } else {
                    tvStatus.text = "STATUS: ENTER IP:PORT (e.g. 192.168.29.97:5000)"
                }
            }
        }

        setupLeftStick()
        setupRightStick()
    }

    private fun saveLastIp(ip: String) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_IP, ip).apply()
    }

    private fun saveThrottleSpringState(isCentered: Boolean) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_THROTTLE_SPRING, isCentered).apply()
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val savedIp = prefs.getString(KEY_LAST_IP, "")
        if (!savedIp.isNullOrEmpty()) {
            etServerIp.setText(savedIp)
        }

        val isSpringCentered = prefs.getBoolean(KEY_THROTTLE_SPRING, false)
        btnThrottleCentering.isChecked = isSpringCentered
    }

    private fun startConnectionLoop(ip: String, port: Int) {
        Thread {
            while (shouldReconnect && !isConnected) {
                try {
                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTING..."
                        tvStatus.setTextColor(android.graphics.Color.YELLOW)
                    }

                    socket = Socket(ip, port)
                    outputWriter = PrintWriter(socket!!.getOutputStream(), true)
                    isConnected = true

                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTED"
                        tvStatus.setTextColor(android.graphics.Color.GREEN)
                        btnConnectWifi.text = "DISCONNECT"
                    }
                    break
                } catch (e: Exception) {
                    isConnected = false
                    runOnUiThread {
                        tvStatus.text = "STATUS: RETRYING..."
                        tvStatus.setTextColor(android.graphics.Color.RED)
                        btnConnectWifi.text = "CONNECT"
                    }
                    Thread.sleep(3000)
                }
            }
        }.start()
    }

    private fun disconnectFromServer() {
        shouldReconnect = false
        try {
            socket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        socket = null
        outputWriter = null
        isConnected = false

        runOnUiThread {
            tvStatus.text = "STATUS: DISCONNECTED"
            tvStatus.setTextColor(android.graphics.Color.RED)
            btnConnectWifi.text = "CONNECT"
        }
    }

    private fun setupLeftStick() {
        leftStickContainer.setOnTouchListener { _, event ->
            val maxRadius = (leftStickContainer.width / 2 - thumbLeft.width / 2).toFloat()
            val centerX = leftStickContainer.width / 2f
            val centerY = leftStickContainer.height / 2f

            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    var x = event.x - centerX
                    var y = event.y - centerY
                    val distance = hypot(x, y)

                    if (distance > maxRadius) {
                        x = (x * maxRadius / distance)
                        y = (y * maxRadius / distance)
                    }

                    thumbLeft.translationX = x
                    thumbLeft.translationY = y

                    rudder = mapRange(x, -maxRadius, maxRadius, 0f, 32767f).toInt()
                    throttle = mapRange(-y, -maxRadius, maxRadius, 0f, 32767f).toInt()

                    sendJoystickData()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (btnThrottleCentering.isChecked) {
                        thumbLeft.animate().translationX(0f).translationY(0f).setDuration(100).start()
                        throttle = 16384
                    } else {
                        thumbLeft.animate().translationX(0f).setDuration(100).start()
                    }
                    rudder = 16384
                    sendJoystickData()
                }
            }
            true
        }
    }

    private fun setupRightStick() {
        rightStickContainer.setOnTouchListener { _, event ->
            val maxRadius = (rightStickContainer.width / 2 - thumbRight.width / 2).toFloat()
            val centerX = rightStickContainer.width / 2f
            val centerY = rightStickContainer.height / 2f

            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    var x = event.x - centerX
                    var y = event.y - centerY
                    val distance = hypot(x, y)

                    if (distance > maxRadius) {
                        x = (x * maxRadius / distance)
                        y = (y * maxRadius / distance)
                    }

                    thumbRight.translationX = x
                    thumbRight.translationY = y

                    aileron = mapRange(x, -maxRadius, maxRadius, 0f, 32767f).toInt()
                    // Pitch axis reversed from -y to y below:
                    elevator = mapRange(y, -maxRadius, maxRadius, 0f, 32767f).toInt()

                    sendJoystickData()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    thumbRight.animate().translationX(0f).translationY(0f).setDuration(100).start()
                    aileron = 16384
                    elevator = 16384
                    sendJoystickData()
                }
            }
            true
        }
    }

    private fun mapRange(value: Float, inMin: Float, inMax: Float, outMin: Float, outMax: Float): Float {
        return (value - inMin) * (outMax - outMin) / (inMax - inMin) + outMin
    }

    private fun sendJoystickData() {
        if (!isConnected || outputWriter == null) return
        Thread {
            try {
                val payload = "$aileron,$elevator,$throttle,$rudder"
                outputWriter?.println(payload)
                if (outputWriter!!.checkError()) {
                    throw Exception("Socket write error")
                }
            } catch (e: Exception) {
                isConnected = false
                runOnUiThread {
                    tvStatus.text = "STATUS: CONNECTION LOST"
                    tvStatus.setTextColor(android.graphics.Color.RED)
                    btnConnectWifi.text = "CONNECT"
                }
                if (shouldReconnect && targetIp.isNotEmpty() && targetPort > 0) {
                    startConnectionLoop(targetIp, targetPort)
                }
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        shouldReconnect = false
        try {
            socket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
