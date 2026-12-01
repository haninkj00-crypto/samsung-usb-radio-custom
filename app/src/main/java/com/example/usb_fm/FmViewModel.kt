package com.example.usb_fm

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.location.Location
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.usb_fm.data.FavoriteManager
import com.example.usb_fm.data.Routine
import com.example.usb_fm.data.RoutineManager
import com.example.usb_fm.data.Station
import com.example.usb_fm.data.TimetableManager
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FmUiState(
    val isConnected: Boolean = false,
    val isPoweredOn: Boolean = false,
    val currentFrequency: Double = 89.1,
    val volume: Int = 10,
    val isMuted: Boolean = true,
    val inputBuffer: String = "",
    val statusMessage: String = "Plug in earphones",
    val stationName: String = "Unknown Station",
    val programInfo: String = "No info",
    val strictOddTuning: Boolean = true,
    val channelSpacing: Double = 0.2,
    val suggestions: List<Station> = emptyList(),
    val userLat: Double? = null,
    val userLon: Double? = null,
    val isFavorite: Boolean = false,
    val favorites: List<Double> = emptyList(),
    val isSpeakerOn: Boolean = false,
    val isRecording: Boolean = false,
    val routines: List<Routine> = emptyList()
)

class FmViewModel(application: Application) : AndroidViewModel(application) {
    private val timetableManager = TimetableManager(application)
    private val favoriteManager = FavoriteManager(application)
    private val routineManager = RoutineManager(application)
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(application)

    private val _uiState = MutableStateFlow(
        FmUiState(
            favorites = favoriteManager.getFavorites(),
            routines = routineManager.getRoutines()
        )
    )
    val uiState = _uiState.asStateFlow()

    private var radioService: RadioService? = null
    private var serviceStateJob: Job? = null
    private var isServiceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as RadioService.RadioBinder
            val svc = binder.getService()
            radioService = svc
            isServiceBound = true

            val lat = _uiState.value.userLat
            val lon = _uiState.value.userLon
            if (lat != null && lon != null) {
                svc.updateLocation(lat, lon)
            }

            serviceStateJob?.cancel()
            serviceStateJob = viewModelScope.launch {
                svc.state.collect { engine ->
                    val uLat = _uiState.value.userLat
                    val uLon = _uiState.value.userLon
                    val suggestions = if (uLat != null && uLon != null) {
                        timetableManager.getTopSuggestions(uLat, uLon).take(6)
                    } else {
                        emptyList()
                    }
                    _uiState.update {
                        it.copy(
                            isConnected = engine.isConnected,
                            isPoweredOn = engine.isPoweredOn,
                            currentFrequency = engine.currentFrequency,
                            volume = engine.volume,
                            isMuted = engine.isMuted,
                            statusMessage = engine.statusMessage,
                            stationName = engine.stationName,
                            isFavorite = favoriteManager.isFavorite(engine.currentFrequency),
                            suggestions = suggestions,
                            programInfo = if (uLat != null && uLon != null) {
                                "Signal optimized for your location"
                            } else {
                                "No GPS info"
                            },
                            isSpeakerOn = engine.isSpeakerOn,
                            isRecording = engine.isRecording
                        )
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceStateJob?.cancel()
            serviceStateJob = null
            isServiceBound = false
            radioService = null
        }
    }

    init {
        val intent = Intent(application, RadioService::class.java)
        application.startForegroundService(intent)
        application.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    fun updateLocation(lat: Double, lon: Double) {
        _uiState.update {
            it.copy(
                userLat = lat,
                userLon = lon,
                suggestions = timetableManager.getTopSuggestions(lat, lon).take(6),
                programInfo = "Signal optimized for your location"
            )
        }
        radioService?.updateLocation(lat, lon)
    }

    fun startLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED && ActivityCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        fusedLocationClient.lastLocation.addOnSuccessListener { location: Location? ->
            location?.let { updateLocation(it.latitude, it.longitude) }
        }

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60000)
            .setMinUpdateIntervalMillis(30000)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            object : LocationCallback() {
                override fun onLocationResult(locationResult: LocationResult) {
                    for (location in locationResult.locations) {
                        updateLocation(location.latitude, location.longitude)
                    }
                }
            },
            Looper.getMainLooper()
        )
    }

    fun checkConnection() {
        radioService?.checkConnection()
    }

    fun togglePower(on: Boolean) {
        if (on) radioService?.powerOn() else radioService?.powerOff()
    }

    fun setFrequency(mhz: Double) {
        _uiState.update { it.copy(inputBuffer = "") }
        radioService?.setFrequency(mhz)
    }

    fun tuneDelta(delta: Double) {
        val newFreq = (_uiState.value.currentFrequency + delta).coerceIn(87.5, 108.0)
        val roundedFreq = Math.round(newFreq * 10.0) / 10.0

        val finalFreq = if (_uiState.value.strictOddTuning) {
            val freqInt = Math.round(roundedFreq * 10).toInt()
            if (freqInt % 2 == 0) {
                if (delta > 0) (freqInt + 1) / 10.0 else (freqInt - 1) / 10.0
            } else {
                roundedFreq
            }
        } else {
            roundedFreq
        }
        setFrequency(finalFreq)
    }

    fun setVolume(vol: Int) {
        radioService?.setVolume(vol)
    }

    fun mute() {
        radioService?.pauseByUser()
    }

    fun unmute() {
        radioService?.resumeByUser()
    }

    fun onNumberClick(num: Int) {
        val currentBuffer = _uiState.value.inputBuffer + num.toString()
        _uiState.update { it.copy(inputBuffer = currentBuffer) }
        processInputBuffer(currentBuffer)
    }

    private fun processInputBuffer(buffer: String) {
        if (buffer.isEmpty()) return

        val firstChar = buffer[0]
        if (firstChar == '1') {
            if (buffer.length == 4) {
                val freq = buffer.toDoubleOrNull()?.let { it / 10.0 }
                if (freq != null && freq in 87.5..108.0) {
                    setFrequency(freq)
                } else {
                    _uiState.update { it.copy(inputBuffer = "") }
                }
            } else if (buffer.length > 4) {
                _uiState.update { it.copy(inputBuffer = buffer.takeLast(1)) }
                processInputBuffer(_uiState.value.inputBuffer)
            }
        } else if (firstChar == '8' || firstChar == '9') {
            if (buffer.length == 3) {
                val freq = buffer.toDoubleOrNull()?.let { it / 10.0 }
                if (freq != null && freq in 87.5..108.0) {
                    setFrequency(freq)
                } else {
                    _uiState.update { it.copy(inputBuffer = "") }
                }
            } else if (buffer.length > 3) {
                _uiState.update { it.copy(inputBuffer = buffer.takeLast(1)) }
                processInputBuffer(_uiState.value.inputBuffer)
            }
        } else {
            _uiState.update { it.copy(inputBuffer = "") }
        }
    }

    fun clearInput() {
        _uiState.update { it.copy(inputBuffer = "") }
    }

    fun updateSettings(strictOdd: Boolean, spacing: Double) {
        _uiState.update {
            it.copy(
                strictOddTuning = strictOdd,
                channelSpacing = spacing
            )
        }
        radioService?.setChannelSpacing(spacing)
    }

    fun seek(up: Boolean) {
        radioService?.seek(up)
    }

    override fun onCleared() {
        serviceStateJob?.cancel()
        if (isServiceBound) {
            runCatching { getApplication<Application>().unbindService(serviceConnection) }
            isServiceBound = false
        }
        super.onCleared()
    }

    fun toggleFavorite() {
        val freq = _uiState.value.currentFrequency
        if (favoriteManager.isFavorite(freq)) {
            favoriteManager.removeFavorite(freq)
        } else {
            favoriteManager.addFavorite(freq)
        }
        _uiState.update {
            it.copy(
                isFavorite = favoriteManager.isFavorite(freq),
                favorites = favoriteManager.getFavorites()
            )
        }
    }

    fun toggleSpeaker(on: Boolean) {
        radioService?.toggleSpeaker(on)
    }

    fun toggleRecording() {
        radioService?.toggleRecording()
    }

    fun saveRoutine(routine: Routine) {
        routineManager.saveRoutine(routine)
        _uiState.update { it.copy(routines = routineManager.getRoutines()) }
    }

    fun deleteRoutine(id: String) {
        routineManager.deleteRoutine(id)
        _uiState.update { it.copy(routines = routineManager.getRoutines()) }
    }

    fun terminateApp() {
        radioService?.shutdownCompletely()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}