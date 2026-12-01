package com.example.usb_fm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media.VolumeProviderCompat
import androidx.media.session.MediaButtonReceiver
import com.example.usb_fm.BesFmConstants.BesCmd
import com.example.usb_fm.data.TimetableManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Locale

data class RadioEngineState(
    val isConnected: Boolean = false,
    val isPoweredOn: Boolean = false,
    val currentFrequency: Double = 89.1,
    val volume: Int = 10,
    val isMuted: Boolean = true,
    val userPaused: Boolean = true,
    val focusPaused: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isRecording: Boolean = false,
    val statusMessage: String = "Plug in earphones",
    val stationName: String = "89.1"
)

class RadioService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var besFmManager: BesFmManager
    private lateinit var audioManager: AudioManager
    private lateinit var timetableManager: TimetableManager

    private var mediaSession: MediaSessionCompat? = null
    private var volumeProvider: VolumeProviderCompat? = null
    private var focusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false

    private var silentTrack: AudioTrack? = null
    private var silentJob: Job? = null

    private var speakerBridgeJob: Job? = null
    private var recordJob: Job? = null

    private var userLat: Double? = null
    private var userLon: Double? = null

    private val _state = MutableStateFlow(RadioEngineState())
    val state = _state.asStateFlow()

    private val channelId = "RadioServiceChannel"
    private val notificationId = 1

    inner class RadioBinder : Binder() {
        fun getService(): RadioService = this@RadioService
    }

    private val binder = RadioBinder()

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }

            when (intent.action) {
                BesFmManager.ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null) {
                        serviceScope.launch { connectOpenedDevice(device) }
                    } else {
                        _state.update { it.copy(statusMessage = "USB permission denied") }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null &&
                        device.vendorId == BesFmConstants.VENDOR_ID &&
                        BesFmConstants.PRODUCT_IDS.contains(device.productId)
                    ) {
                        serviceScope.launch { handleDisconnected() }
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        besFmManager = BesFmManager(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        timetableManager = TimetableManager(this)

        createNotificationChannel()
        initMediaSession()

        val filter = IntentFilter().apply {
            addAction(BesFmManager.ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        checkConnection()
    }

    private fun initMediaSession() {
        volumeProvider = object : VolumeProviderCompat(VOLUME_CONTROL_ABSOLUTE, 15, _state.value.volume) {
            override fun onSetVolumeTo(volume: Int) {
                setVolume(volume.coerceIn(0, 15))
            }

            override fun onAdjustVolume(direction: Int) {
                if (direction == 0) return
                val next = (_state.value.volume + if (direction > 0) 1 else -1).coerceIn(0, 15)
                setVolume(next)
            }
        }

        mediaSession = MediaSessionCompat(this, "BesRadioSession").apply {
            setPlaybackToRemote(volumeProvider)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    resumeByUser()
                }

                override fun onPause() {
                    pauseByUser()
                }

                override fun onStop() {
                    powerOff()
                }
            })
            isActive = true
        }
        syncPlaybackStateAndNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(notificationId, buildNotification())
        MediaButtonReceiver.handleIntent(mediaSession, intent)

        if (!_state.value.isConnected) {
            checkConnection()
        }

        when (intent?.getStringExtra("ACTION")) {
            "ALARM" -> {
                val freq = intent.getDoubleExtra("FREQUENCY", 89.1)
                val vol = intent.getIntExtra("VOLUME", 10)
                serviceScope.launch { ensureConnectedAndStart(freq, vol) }
            }
            "STOP", "ACTION_CLOSE" -> powerOff()
            "ACTION_PLAY" -> resumeByUser()
            "ACTION_PAUSE" -> pauseByUser()
        }
        return START_STICKY
    }

    fun updateLocation(lat: Double?, lon: Double?) {
        userLat = lat
        userLon = lon
        val name = timetableManager.getStationName(_state.value.currentFrequency, lat, lon)
        _state.update { it.copy(stationName = name) }
        syncPlaybackStateAndNotification()
    }

    fun checkConnection() {
        serviceScope.launch {
            val device = besFmManager.findDevice()
            if (device == null) {
                _state.update { it.copy(isConnected = false, statusMessage = "No device found") }
                return@launch
            }
            if (!besFmManager.hasPermission(device)) {
                besFmManager.requestPermission(device)
                _state.update { it.copy(statusMessage = "Requesting USB permission...") }
                return@launch
            }
            connectOpenedDevice(device)
        }
    }

    private suspend fun connectOpenedDevice(device: UsbDevice) {
        if (!besFmManager.openDevice(device)) {
            _state.update { it.copy(isConnected = false, statusMessage = "Failed to open USB interface") }
            return
        }
        val powerOn = besFmManager.isPowerOn()
        val freq = besFmManager.getCurrentChannel() ?: _state.value.currentFrequency
        val vol = (besFmManager.get(BesCmd.GET_CURRENT_VOLUME) ?: _state.value.volume).coerceIn(0, 15)
        val muted = besFmManager.get(BesCmd.GET_MUTE_STATE) == 1
        val station = timetableManager.getStationName(freq, userLat, userLon)

        volumeProvider?.currentVolume = vol
        _state.update {
            it.copy(
                isConnected = true,
                isPoweredOn = powerOn,
                currentFrequency = freq,
                volume = vol,
                isMuted = muted,
                userPaused = !powerOn || muted,
                focusPaused = false,
                stationName = station,
                statusMessage = "Connected"
            )
        }
        if (powerOn && !muted) {
            acquireAudioFocusAndHold()
        }
        syncPlaybackStateAndNotification()
    }

    private suspend fun handleDisconnected() {
        stopRecording()
        stopSpeakerBridge()
        releaseAudioFocusAndHold()
        besFmManager.closeDevice()
        _state.update {
            it.copy(
                isConnected = false,
                isPoweredOn = false,
                isMuted = true,
                userPaused = true,
                focusPaused = false,
                isSpeakerOn = false,
                isRecording = false,
                statusMessage = "Earphones disconnected"
            )
        }
        syncPlaybackStateAndNotification()
    }

    private suspend fun ensureConnectedAndStart(freq: Double, vol: Int) {
        if (!_state.value.isConnected) {
            val device = besFmManager.findDevice() ?: return
            if (!besFmManager.hasPermission(device)) return
            connectOpenedDevice(device)
        }
        powerOn(initialFreq = freq, initialVol = vol)
    }

    fun powerOn(initialFreq: Double? = null, initialVol: Int? = null) {
        serviceScope.launch {
            if (!_state.value.isConnected) return@launch
            val targetFreq = initialFreq ?: _state.value.currentFrequency
            val targetVol = (initialVol ?: _state.value.volume).coerceIn(0, 15)

            if (!besFmManager.set(BesCmd.SET_POWER_STATE, 1)) {
                _state.update { it.copy(statusMessage = "Power ON failed") }
                return@launch
            }
            besFmManager.set(BesCmd.SET_VOLUME, targetVol)
            besFmManager.setChannel(targetFreq)
            besFmManager.set(BesCmd.SET_MUTE, 0)

            volumeProvider?.currentVolume = targetVol
            val station = timetableManager.getStationName(targetFreq, userLat, userLon)

            _state.update {
                it.copy(
                    isPoweredOn = true,
                    currentFrequency = targetFreq,
                    volume = targetVol,
                    isMuted = false,
                    userPaused = false,
                    focusPaused = false,
                    stationName = station
                )
            }
            acquireAudioFocusAndHold()
            syncPlaybackStateAndNotification()
        }
    }

    fun powerOff() {
        serviceScope.launch {
            stopRecording()
            stopSpeakerBridge()
            if (_state.value.isConnected) {
                besFmManager.powerOffAll()
            }
            releaseAudioFocusAndHold()
            _state.update {
                it.copy(
                    isPoweredOn = false,
                    isMuted = true,
                    userPaused = true,
                    focusPaused = false,
                    isSpeakerOn = false
                )
            }
            syncPlaybackStateAndNotification()
        }
    }

    fun pauseByUser() {
        serviceScope.launch {
            if (_state.value.isConnected) {
                besFmManager.set(BesCmd.SET_MUTE, 1)
            }
            _state.update { it.copy(isMuted = true, userPaused = true, focusPaused = false) }
            syncPlaybackStateAndNotification()
        }
    }

    fun resumeByUser() {
        serviceScope.launch {
            if (!_state.value.isConnected) return@launch
            if (!_state.value.isPoweredOn) {
                powerOn()
                return@launch
            }
            if (!acquireAudioFocusAndHold()) {
                _state.update { it.copy(statusMessage = "AudioFocus denied") }
                return@launch
            }
            besFmManager.set(BesCmd.SET_MUTE, 0)
            _state.update { it.copy(isMuted = false, userPaused = false, focusPaused = false) }
            syncPlaybackStateAndNotification()
        }
    }

    fun setFrequency(mhz: Double) {
        serviceScope.launch {
            if (_state.value.isConnected && !besFmManager.setChannel(mhz)) return@launch
            val station = timetableManager.getStationName(mhz, userLat, userLon)
            _state.update { it.copy(currentFrequency = mhz, stationName = station) }
            syncPlaybackStateAndNotification()
        }
    }

    fun setChannelSpacing(spacingMhz: Double) {
        serviceScope.launch {
            if (_state.value.isConnected) {
                besFmManager.setChannelSpacing(spacingMhz)
            }
        }
    }

    fun setVolume(vol: Int) {
        val clamped = vol.coerceIn(0, 15)
        serviceScope.launch {
            if (_state.value.isConnected && !besFmManager.set(BesCmd.SET_VOLUME, clamped)) return@launch
            volumeProvider?.currentVolume = clamped
            _state.update { it.copy(volume = clamped) }
        }
    }

    fun seek(up: Boolean) {
        serviceScope.launch {
            if (!_state.value.isConnected) return@launch
            besFmManager.set(BesCmd.SET_SEEK_START, if (up) 1 else 2)
            repeat(15) {
                delay(150)
                val q = besFmManager.query()
                if (q != null && q[0].toInt() == 0) {
                    val newFreq = besFmManager.getCurrentChannel() ?: return@launch
                    val station = timetableManager.getStationName(newFreq, userLat, userLon)
                    _state.update { it.copy(currentFrequency = newFreq, stationName = station) }
                    syncPlaybackStateAndNotification()
                    return@launch
                }
            }
            besFmManager.getCurrentChannel()?.let { newFreq ->
                val station = timetableManager.getStationName(newFreq, userLat, userLon)
                _state.update { it.copy(currentFrequency = newFreq, stationName = station) }
                syncPlaybackStateAndNotification()
            }
        }
    }

    private fun acquireAudioFocusAndHold(): Boolean {
        if (!hasAudioFocus) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val listener = AudioManager.OnAudioFocusChangeListener { change ->
                serviceScope.launch {
                    when (change) {
                        AudioManager.AUDIOFOCUS_LOSS -> {
                            hasAudioFocus = false
                            if (_state.value.isConnected) besFmManager.set(BesCmd.SET_MUTE, 1)
                            _state.update { it.copy(isMuted = true, focusPaused = true) }
                            syncPlaybackStateAndNotification()
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                            if (_state.value.isConnected) besFmManager.set(BesCmd.SET_MUTE, 1)
                            _state.update { it.copy(isMuted = true, focusPaused = true) }
                            syncPlaybackStateAndNotification()
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                            if (_state.value.isConnected) {
                                besFmManager.set(BesCmd.SET_VOLUME, (_state.value.volume / 2).coerceAtLeast(1))
                            }
                        }
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            hasAudioFocus = true
                            if (_state.value.isConnected) {
                                besFmManager.set(BesCmd.SET_VOLUME, _state.value.volume)
                            }
                            if (_state.value.focusPaused && !_state.value.userPaused && _state.value.isPoweredOn) {
                                if (_state.value.isConnected) besFmManager.set(BesCmd.SET_MUTE, 0)
                                _state.update { it.copy(isMuted = false, focusPaused = false) }
                                syncPlaybackStateAndNotification()
                            }
                        }
                    }
                }
            }

            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(listener)
                .build()

            if (audioManager.requestAudioFocus(req) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                return false
            }
            focusRequest = req
            hasAudioFocus = true
        }

        if (silentTrack == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val minBuf = AudioTrack.getMinBufferSize(
                48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(48000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.play()
                silentTrack = track
                silentJob?.cancel()
                silentJob = serviceScope.launch(Dispatchers.IO) {
                    val zeros = ShortArray(2048)
                    while (isActive && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.write(zeros, 0, zeros.size)
                        delay(20)
                    }
                }
            } else {
                track.release()
            }
        }
        return true
    }

    private fun releaseAudioFocusAndHold() {
        silentJob?.cancel()
        silentJob = null
        silentTrack?.let {
            runCatching { it.stop() }
            it.release()
        }
        silentTrack = null

        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        hasAudioFocus = false
    }

    private var pcmBridgeJob: kotlinx.coroutines.Job? = null
    private val wavLock = Any()
    private var wavRaf: RandomAccessFile? = null
    private var wavFile: File? = null
    private var wavTotalBytes: Long = 0L

    fun toggleSpeaker(on: Boolean) {
        serviceScope.launch {
            if (!_state.value.isConnected || !_state.value.isPoweredOn) return@launch
            if (on) {
                if (ActivityCompat.checkSelfPermission(this@RadioService, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    _state.update { it.copy(statusMessage = "RECORD_AUDIO permission required") }
                    return@launch
                }
                _state.update { it.copy(isSpeakerOn = true) }
                if (!ensurePcmBridgeRunning()) {
                    _state.update { it.copy(isSpeakerOn = false) }
                }
            } else {
                stopSpeakerBridge()
            }
        }
    }

    private suspend fun stopSpeakerBridge() {
        _state.update { it.copy(isSpeakerOn = false) }
        if (!_state.value.isRecording) {
            stopPcmBridge(restoreNormal = _state.value.isConnected && _state.value.isPoweredOn)
        }
    }

    fun toggleRecording() {
        serviceScope.launch {
            if (_state.value.isRecording) stopRecording() else startRecording()
        }
    }

    private suspend fun startRecording() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _state.update { it.copy(statusMessage = "RECORD_AUDIO permission denied") }
            return
        }
        if (!_state.value.isConnected || !_state.value.isPoweredOn) return
        if (_state.value.isRecording) return

        val sampleRate = 48000
        val opened = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                    .format(System.currentTimeMillis())
                val radioDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "RadioRecordings"
                ).apply { if (!exists()) mkdirs() }
                val file = File(radioDir, "FM_${_state.value.currentFrequency}_$timestamp.wav")
                val raf = RandomAccessFile(file, "rw")
                writeWavHeader(raf, 2, sampleRate, 16)
                file to raf
            }.getOrNull()
        }

        if (opened == null) {
            _state.update { it.copy(statusMessage = "Failed to create WAV file") }
            return
        }

        synchronized(wavLock) {
            wavFile = opened.first
            wavRaf = opened.second
            wavTotalBytes = 0L
        }
        _state.update { it.copy(isRecording = true, statusMessage = "Recording...") }

        if (!ensurePcmBridgeRunning()) {
            finalizeWavFile(saveNotice = false)
            _state.update { it.copy(isRecording = false) }
        }
    }

    private suspend fun stopRecording() {
        val wasRecording = _state.value.isRecording
        _state.update { it.copy(isRecording = false) }
        if (wasRecording) {
            finalizeWavFile(saveNotice = true)
        }
        if (!_state.value.isSpeakerOn) {
            stopPcmBridge(restoreNormal = _state.value.isConnected && _state.value.isPoweredOn)
        }
    }

    private suspend fun finalizeWavFile(saveNotice: Boolean) {
        val (file, raf, total) = synchronized(wavLock) {
            val triple = Triple(wavFile, wavRaf, wavTotalBytes)
            wavFile = null
            wavRaf = null
            wavTotalBytes = 0L
            triple
        }
        if (raf != null) {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    updateWavHeader(raf, total)
                    raf.close()
                }
            }
            if (saveNotice && file != null) {
                _state.update { it.copy(statusMessage = "Saved: ${file.name}") }
            }
        }
    }

    private suspend fun ensurePcmBridgeRunning(): Boolean {
        if (pcmBridgeJob?.isActive == true) return true

        val usbIn = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }
        val usbOut = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }
        val builtInSpeaker = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

        if (usbIn == null) {
            _state.update { it.copy(statusMessage = "USB audio input not found") }
            return false
        }

        val st = _state.value
        if (!besFmManager.isRecordingMode()) {
            val ok = besFmManager.switchToUsbPcmMode(st.currentFrequency, st.volume, st.isMuted)
            if (!ok) {
                _state.update { it.copy(statusMessage = "Failed to switch BES USB PCM mode") }
                return false
            }
        }

        pcmBridgeJob = serviceScope.launch(Dispatchers.IO) {
            val rate = 48000
            val inBufSize = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val outBufSize = AudioTrack.getMinBufferSize(
                rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )

            val recorder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.DEFAULT)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(inBufSize * 2)
                .build()

            val player = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(outBufSize * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            try {
                if (recorder.state != AudioRecord.STATE_INITIALIZED || player.state != AudioTrack.STATE_INITIALIZED) {
                    _state.update { it.copy(statusMessage = "PCM bridge init failed") }
                    return@launch
                }

                var currentSpeaker = _state.value.isSpeakerOn
                recorder.preferredDevice = usbIn
                player.preferredDevice = if (currentSpeaker) builtInSpeaker else usbOut

                recorder.startRecording()
                player.play()
                android.util.Log.i(
                    "RadioService",
                    "PCM bridge started: in=${recorder.routedDevice?.productName}(${recorder.routedDevice?.type}), out=${player.routedDevice?.productName}(${player.routedDevice?.type})"
                )

                val buf = ByteArray(inBufSize)
                while (isActive && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val wantSpeaker = _state.value.isSpeakerOn
                    if (wantSpeaker != currentSpeaker) {
                        val targetOut = if (wantSpeaker) builtInSpeaker else usbOut
                        if (targetOut != null) {
                            player.preferredDevice = targetOut
                            currentSpeaker = wantSpeaker
                        }
                    }

                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        player.write(buf, 0, read)
                        synchronized(wavLock) {
                            wavRaf?.let { raf ->
                                raf.write(buf, 0, read)
                                wavTotalBytes += read
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("RadioService", "PCM bridge error", e)
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
                runCatching { player.stop() }
                player.release()
            }
        }
        return true
    }

    private suspend fun stopPcmBridge(restoreNormal: Boolean) {
        val job = pcmBridgeJob
        pcmBridgeJob = null
        if (job != null) {
            job.cancel()
            runCatching { job.join() }
        }
        if (restoreNormal && _state.value.isConnected) {
            val st = _state.value
            besFmManager.switchToNormalMode(st.currentFrequency, st.volume, st.isMuted)
        }
    }

    private fun writeWavHeader(raf: RandomAccessFile, channels: Int, sampleRate: Int, bitDepth: Int) {
        val byteRate = sampleRate * channels * bitDepth / 8
        raf.setLength(0)
        raf.writeBytes("RIFF")
        raf.writeInt(Integer.reverseBytes(0))
        raf.writeBytes("WAVE")
        raf.writeBytes("fmt ")
        raf.writeInt(Integer.reverseBytes(16))
        raf.writeShort(java.lang.Short.reverseBytes(1).toInt())
        raf.writeShort(java.lang.Short.reverseBytes(channels.toShort()).toInt())
        raf.writeInt(Integer.reverseBytes(sampleRate))
        raf.writeInt(Integer.reverseBytes(byteRate))
        raf.writeShort(java.lang.Short.reverseBytes((channels * bitDepth / 8).toShort()).toInt())
        raf.writeShort(java.lang.Short.reverseBytes(bitDepth.toShort()).toInt())
        raf.writeBytes("data")
        raf.writeInt(Integer.reverseBytes(0))
    }

    private fun updateWavHeader(raf: RandomAccessFile, totalAudioLen: Long) {
        raf.seek(4)
        raf.writeInt(Integer.reverseBytes((totalAudioLen + 36).toInt()))
        raf.seek(40)
        raf.writeInt(Integer.reverseBytes(totalAudioLen.toInt()))
    }

    private fun syncPlaybackStateAndNotification() {
        val st = _state.value
        val isPlaying = st.isPoweredOn && !st.isMuted
        val pbState = when {
            !st.isPoweredOn -> PlaybackStateCompat.STATE_STOPPED
            isPlaying -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val stateObj = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_STOP
            )
            .setState(pbState, 0L, 1.0f)
            .build()
        mediaSession?.setPlaybackState(stateObj)

        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(notificationId, buildNotification())
    }

    private fun buildNotification(): Notification {
        val st = _state.value
        val isPlaying = st.isPoweredOn && !st.isMuted

        val openPending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val playPauseIntent = Intent(this, RadioService::class.java).apply {
            putExtra("ACTION", if (isPlaying) "ACTION_PAUSE" else "ACTION_PLAY")
        }
        val playPausePending = PendingIntent.getService(
            this, 1, playPauseIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val closeIntent = Intent(this, RadioService::class.java).apply {
            putExtra("ACTION", "ACTION_CLOSE")
        }
        val closePending = PendingIntent.getService(
            this, 2, closeIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, channelId)
            .setContentTitle("BES FM ${"%.1f".format(st.currentFrequency)} MHz")
            .setContentText(st.stationName)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPending)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(
                        this,
                        if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                    ),
                    if (isPlaying) "Pause" else "Play",
                    playPausePending
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    closePending
                ).build()
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken?.token as? android.media.session.MediaSession.Token)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    private fun createNotificationChannel() {
        val serviceChannel = NotificationChannel(
            channelId,
            "Radio Service Channel",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(serviceChannel)
    }

    fun shutdownCompletely() {
        serviceScope.launch {
            powerOff()
            besFmManager.closeDevice()
            mediaSession?.isActive = false
            mediaSession?.release()
            mediaSession = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        serviceScope.cancel()
        super.onDestroy()
    }
}
