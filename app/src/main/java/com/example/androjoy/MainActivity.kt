package com.example.androjoy

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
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
import java.util.UUID
import kotlin.math.hypot

class MainActivity : ComponentActivity() {

    private lateinit var etServerIp: EditText
    private lateinit var btnConnectWifi: Button
    private lateinit var btnBluetoothMenu: Button
    private lateinit var btnThrottleCentering: ToggleButton
    private lateinit var tvStatus: TextView
    private lateinit var leftStickContainer: RelativeLayout
    private lateinit var rightStickContainer: RelativeLayout
    private lateinit var thumbLeft: ImageView
    private lateinit var thumbRight: ImageView

    private var tcpSocket: Socket? = null
    private var btSocket: BluetoothSocket? = null
    private var outputWriter: PrintWriter? = null
    private var bluetoothAdapter: BluetoothAdapter? = null

    private var isConnected = false
    private var shouldReconnect = false
    private var targetIp = ""
    private var targetPort = 0
    private var targetBtMac = "" // Only stored locally when selected from BT menu

    // AETR Axis values (Range: 0 to 32767 for vJoy)
    private var throttle = 0
    private var rudder = 16384
    private var elevator = 16384
    private var aileron = 16384

    companion object {
        private const val PREFS_NAME = "AndroJoyPrefs"
        private const val KEY_LAST_IP = "last_ip_address"
        private const val KEY_THROTTLE_SPRING = "throttle_spring_state"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etServerIp = findViewById(R.id.etServerIp)
        btnConnectWifi = findViewById(R.id.btnConnectWifi)
        btnBluetoothMenu = findViewById(R.id.btnBluetoothMenu)
        btnThrottleCentering = findViewById(R.id.btnThrottleCentering)
        tvStatus = findViewById(R.id.tvStatus)
        leftStickContainer = findViewById(R.id.leftStickContainer)
        rightStickContainer = findViewById(R.id.rightStickContainer)
        thumbLeft = findViewById(R.id.thumbLeft)
        thumbRight = findViewById(R.id.thumbRight)

        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter()
        loadPreferences() // Only loads TCP IP preferences

        btnThrottleCentering.setOnCheckedChangeListener { _, isChecked ->
            saveThrottleSpringState(isChecked)
        }

        // Handle BT Devices Button: Open list, pick device, clear TCP targets, and connect directly to Bluetooth
        btnBluetoothMenu.setOnClickListener {
            showPairedDevicesDialog()
        }

        // Connect Button: Handles TCP based on input box, dropping any active Bluetooth connection first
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
                        saveLastIp(input) // Save only TCP IP
                        shouldReconnect = true

                        // Drop Bluetooth if it was active and fallback to TCP
                        if (btSocket != null) {
                            try { btSocket?.close() } catch (e: Exception) { e.printStackTrace() }
                            btSocket = null
                        }
                        targetBtMac = ""

                        startTcpConnectionLoop(targetIp, targetPort)
                    } else {
                        tvStatus.text = "STATUS: INVALID PORT NUMBER"
                    }
                } else {
                    tvStatus.text = "STATUS: ENTER VALID IP:PORT"
                }
            }
        }

        setupLeftStick()
        setupRightStick()
    }

    @SuppressLint("MissingPermission")
    private fun showPairedDevicesDialog() {
        if (bluetoothAdapter == null) {
            tvStatus.text = "STATUS: BT NOT SUPPORTED"
            return
        }

        if (!bluetoothAdapter!!.isEnabled) {
            tvStatus.text = "STATUS: PLEASE TURN ON BLUETOOTH"
            return
        }

        val pairedDevices: Set<BluetoothDevice>? = bluetoothAdapter?.bondedDevices
        if (pairedDevices.isNullOrEmpty()) {
            tvStatus.text = "STATUS: NO PAIRED BT DEVICES FOUND"
            return
        }

        val deviceList = ArrayList<BluetoothDevice>()
        deviceList.addAll(pairedDevices)
        val items = arrayOfNulls<String>(deviceList.size)

        for (i in deviceList.indices) {
            items[i] = "${deviceList[i].name}\n${deviceList[i].address}"
        }

        AlertDialog.Builder(this)
            .setTitle("Select Bluetooth Device")
            .setItems(items) { _, which ->
                val selectedDevice = deviceList[which]
                targetBtMac = selectedDevice.address // Store locally, DO NOT display in etServerIp

                // Disconnect any active TCP connection and fall back to Bluetooth
                if (tcpSocket != null) {
                    try { tcpSocket?.close() } catch (e: Exception) { e.printStackTrace() }
                    tcpSocket = null
                }

                shouldReconnect = true
                startBluetoothConnectionLoop(targetBtMac)
            }
            .show()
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
            etServerIp.setText(savedIp) // Only TCP IP configs are loaded/saved here
        }
        val isSpringCentered = prefs.getBoolean(KEY_THROTTLE_SPRING, false)
        btnThrottleCentering.isChecked = isSpringCentered
    }

    private fun startTcpConnectionLoop(ip: String, port: Int) {
        Thread {
            while (shouldReconnect && !isConnected) {
                try {
                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTING (TCP)..."
                        tvStatus.setTextColor(android.graphics.Color.YELLOW)
                    }

                    tcpSocket = Socket(ip, port)
                    outputWriter = PrintWriter(tcpSocket!!.getOutputStream(), true)
                    isConnected = true

                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTED (TCP)"
                        tvStatus.setTextColor(android.graphics.Color.GREEN)
                        btnConnectWifi.text = "DISCONNECT"
                    }
                    break
                } catch (e: Exception) {
                    isConnected = false
                    runOnUiThread {
                        tvStatus.text = "STATUS: TCP RETRYING..."
                        tvStatus.setTextColor(android.graphics.Color.RED)
                        btnConnectWifi.text = "CONNECT"
                    }
                    Thread.sleep(3000)
                }
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothConnectionLoop(macAddress: String) {
        Thread {
            if (bluetoothAdapter == null) {
                runOnUiThread { tvStatus.text = "STATUS: BT NOT SUPPORTED" }
                return@Thread
            }

            while (shouldReconnect && !isConnected) {
                try {
                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTING (BT)..."
                        tvStatus.setTextColor(android.graphics.Color.YELLOW)
                    }

                    val device: BluetoothDevice = bluetoothAdapter!!.getRemoteDevice(macAddress)
                    btSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                    bluetoothAdapter!!.cancelDiscovery()

                    btSocket?.connect()
                    outputWriter = PrintWriter(btSocket!!.outputStream, true)
                    isConnected = true

                    runOnUiThread {
                        tvStatus.text = "STATUS: CONNECTED (BT)"
                        tvStatus.setTextColor(android.graphics.Color.GREEN)
                        btnConnectWifi.text = "DISCONNECT"
                    }
                    break
                } catch (e: Exception) {
                    isConnected = false
                    try { btSocket?.close() } catch (ex: Exception) { }
                    runOnUiThread {
                        tvStatus.text = "STATUS: BT RETRYING..."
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
        try { tcpSocket?.close() } catch (e: Exception) { e.printStackTrace() }
        try { btSocket?.close() } catch (e: Exception) { e.printStackTrace() }
        tcpSocket = null
        btSocket = null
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
                if (shouldReconnect) {
                    if (targetBtMac.isNotEmpty()) {
                        startBluetoothConnectionLoop(targetBtMac)
                    } else if (targetIp.isNotEmpty() && targetPort > 0) {
                        startTcpConnectionLoop(targetIp, targetPort)
                    }
                }
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        shouldReconnect = false
        try { tcpSocket?.close() } catch (e: Exception) { e.printStackTrace() }
        try { btSocket?.close() } catch (e: Exception) { e.printStackTrace() }
    }
}
