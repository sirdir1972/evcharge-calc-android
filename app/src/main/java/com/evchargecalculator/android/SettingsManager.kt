package com.evchargecalculator.android

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlin.math.max

class SettingsManager(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("ev_settings", android.content.Context.MODE_PRIVATE)
    
    private val _batteryCapacity = mutableStateOf(
        preferences.getFloat("batteryCapacity", 75.0f).toDouble()
    )
    val batteryCapacity: State<Double> = _batteryCapacity
    
    private val _stateOfHealth = mutableStateOf(
        preferences.getFloat("stateOfHealth", 0.95f).toDouble() * 100.0
    )
    val stateOfHealth: State<Double> = _stateOfHealth
    
    private val _chargeLosses = mutableStateOf(
        preferences.getFloat("chargeLosses", 0.10f).toDouble() * 100.0
    )
    val chargeLosses: State<Double> = _chargeLosses
    
    // go-eCharger settings
    private val _goEChargerEnabled = mutableStateOf(
        preferences.getBoolean("goEChargerEnabled", false)
    )
    val goEChargerEnabled: State<Boolean> = _goEChargerEnabled
    
    private val _goEChargerIpAddress = mutableStateOf(
        preferences.getString("goEChargerIpAddress", "") ?: ""
    )
    val goEChargerIpAddress: State<String> = _goEChargerIpAddress
    
    private val _goEChargerConnectionStatus = mutableStateOf(loadGoEChargerConnectionStatus())
    val goEChargerConnectionStatus: State<GoEConnectionStatus> = _goEChargerConnectionStatus

    private fun loadGoEChargerConnectionStatus(): GoEConnectionStatus {
        val stored = preferences.getString("goEChargerConnectionStatus", null) ?: return GoEConnectionStatus.UNTESTED
        GoEConnectionStatus.entries.firstOrNull { it.name == stored }?.let {
            return if (it == GoEConnectionStatus.TESTING) GoEConnectionStatus.UNTESTED else it
        }
        // Versions up to 1.2 stored English display text
        return when {
            stored.startsWith("✓") -> GoEConnectionStatus.CONNECTED
            stored.startsWith("✗") -> GoEConnectionStatus.FAILED
            else -> GoEConnectionStatus.UNTESTED
        }
    }
    
    // SOC values persistence
    private val _currentSOC = mutableStateOf(
        preferences.getFloat("currentSOC", 20.0f)
    )
    val currentSOC: State<Float> = _currentSOC
    
    private val _targetSOC = mutableStateOf(
        preferences.getFloat("targetSOC", 80.0f)
    )
    val targetSOC: State<Float> = _targetSOC
    
    // App language selection ("" for system default, or language code e.g. "de", "fr", "en")
    private val _appLanguage = mutableStateOf(
        preferences.getString("appLanguage", "") ?: ""
    )
    val appLanguage: State<String> = _appLanguage
    
    // Optional Renault account, used to read the current charge level from the car
    private val renaultStore = RenaultAccountStore(application)
    private val renaultApi = RenaultApi(
        debugLog = if (application.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            { message -> android.util.Log.d("RenaultApi", message) }
        } else {
            null
        }
    )
    private val _renaultAccount = mutableStateOf(renaultStore.load())
    val renaultAccount: State<RenaultAccount?> = _renaultAccount

    private val _renaultBusy = mutableStateOf(false)
    val renaultBusy: State<Boolean> = _renaultBusy

    /** Last error from signing in or reading the car, shown until the next attempt. */
    private val _renaultError = mutableStateOf<RenaultException?>(null)
    val renaultError: State<RenaultException?> = _renaultError

    /** Last battery status read from the car in this app session. */
    private val _carBattery = mutableStateOf<RenaultBattery?>(null)
    val carBattery: State<RenaultBattery?> = _carBattery

    private val _vehicleStatus = mutableStateOf<RenaultVehicleStatus?>(null)
    /** Everything the car reported on the status page, from the last read in this app session. */
    val vehicleStatus: State<RenaultVehicleStatus?> = _vehicleStatus

    private val _vehicleStatusBusy = mutableStateOf(false)
    val vehicleStatusBusy: State<Boolean> = _vehicleStatusBusy

    private val _vehicleStatusError = mutableStateOf<RenaultException?>(null)
    val vehicleStatusError: State<RenaultException?> = _vehicleStatusError

    fun readVehicleStatus() {
        val account = _renaultAccount.value ?: return
        if (_vehicleStatusBusy.value) return
        _vehicleStatusBusy.value = true
        _vehicleStatusError.value = null
        viewModelScope.launch {
            try {
                val status = renaultApi.vehicleStatus(account.session, account.selectedVin)
                if (_renaultAccount.value == account) _vehicleStatus.value = status
            } catch (e: RenaultException) {
                _vehicleStatusError.value = e
            } finally {
                _vehicleStatusBusy.value = false
            }
        }
    }

    /** When the car was last asked automatically (elapsed realtime), to limit requests to Renault. */
    private var lastAutoCarRead = 0L

    fun renaultLogin(email: String, password: String, country: String) {
        if (_renaultBusy.value) return
        _renaultBusy.value = true
        _renaultError.value = null
        viewModelScope.launch {
            try {
                val login = renaultApi.login(email, password, country)
                val account = RenaultAccount(email.trim(), login.session, login.vehicles, login.vehicles.first().vin)
                renaultStore.save(account)
                _renaultAccount.value = account
                _carBattery.value = null
                lastAutoCarRead = 0L
            } catch (e: RenaultException) {
                _renaultError.value = e
            } finally {
                _renaultBusy.value = false
            }
        }
    }

    fun renaultLogout() {
        renaultStore.clear()
        _renaultAccount.value = null
        _vehicleStatus.value = null
        _renaultError.value = null
        _carBattery.value = null
    }

    fun selectRenaultVehicle(vin: String) {
        val account = _renaultAccount.value ?: return
        if (account.selectedVin == vin) return
        val updated = account.copy(selectedVin = vin)
        renaultStore.save(updated)
        _renaultAccount.value = updated
        _vehicleStatus.value = null
        _carBattery.value = null
        lastAutoCarRead = 0L
    }

    /**
     * Reads the charge level when the app comes to the foreground, at most once a minute.
     * A manually entered value is only replaced if the car reports something new.
     */
    fun readCarSocAutomatically() {
        if (_renaultAccount.value == null || _renaultBusy.value) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastAutoCarRead != 0L && now - lastAutoCarRead < AUTO_CAR_READ_INTERVAL_MS) return
        lastAutoCarRead = now
        readCarSoc(onlyIfChanged = true)
    }

    /** Reads the charge level from the car and uses it as the current charge. */
    fun readCarSoc(onlyIfChanged: Boolean = false) {
        val account = _renaultAccount.value ?: return
        if (_renaultBusy.value) return
        _renaultBusy.value = true
        _renaultError.value = null
        viewModelScope.launch {
            try {
                val battery = renaultApi.batteryStatus(account.session, account.selectedVin)
                if (_renaultAccount.value != account) return@launch
                val previous = _carBattery.value
                _carBattery.value = battery
                if (!onlyIfChanged || previous == null || previous != battery) {
                    setCurrentSOC(battery.level.toFloat())
                }
            } catch (e: RenaultException) {
                _renaultError.value = e
            } finally {
                _renaultBusy.value = false
            }
        }
    }

    fun setAppLanguage(languageCode: String) {
        _appLanguage.value = languageCode
        preferences.edit().putString("appLanguage", languageCode).apply()
    }
    
    fun setBatteryCapacity(capacity: Double) {
        _batteryCapacity.value = capacity
        preferences.edit().putFloat("batteryCapacity", capacity.toFloat()).apply()
    }
    
    fun setStateOfHealth(soh: Double) {
        _stateOfHealth.value = soh
        preferences.edit().putFloat("stateOfHealth", (soh / 100.0).toFloat()).apply()
    }
    
    fun setChargeLosses(losses: Double) {
        _chargeLosses.value = losses
        preferences.edit().putFloat("chargeLosses", (losses / 100.0).toFloat()).apply()
    }
    
    // Calculate effective battery capacity considering SOH
    val effectiveBatteryCapacity: Double
        get() = batteryCapacity.value * (stateOfHealth.value / 100.0)
    
    // Calculate required energy including losses
    fun calculateRequiredEnergy(from: Double, to: Double): Double {
        val socDifference = to - from
        val baseEnergyNeeded = effectiveBatteryCapacity * (socDifference / 100.0)
        val energyWithLosses = baseEnergyNeeded * (1.0 + chargeLosses.value / 100.0)
        return max(0.0, energyWithLosses)
    }
    
    // go-eCharger settings management
    fun setGoEChargerEnabled(enabled: Boolean) {
        _goEChargerEnabled.value = enabled
        preferences.edit().putBoolean("goEChargerEnabled", enabled).apply()
    }
    
    fun setGoEChargerIpAddress(ipAddress: String) {
        _goEChargerIpAddress.value = ipAddress
        preferences.edit().putString("goEChargerIpAddress", ipAddress).apply()
    }
    
    fun setGoEChargerConnectionStatus(status: GoEConnectionStatus) {
        _goEChargerConnectionStatus.value = status
        preferences.edit().putString("goEChargerConnectionStatus", status.name).apply()
    }
    
    // SOC values management with validation
    fun setCurrentSOC(soc: Float) {
        val clampedSoc = soc.coerceIn(0f, 100f)
        
        // If current SOC would exceed target SOC, adjust target SOC upward
        if (clampedSoc > _targetSOC.value) {
            _targetSOC.value = clampedSoc
            preferences.edit().putFloat("targetSOC", clampedSoc).apply()
        }
        
        _currentSOC.value = clampedSoc
        preferences.edit().putFloat("currentSOC", clampedSoc).apply()
    }
    
    fun setTargetSOC(soc: Float) {
        val clampedSoc = soc.coerceIn(0f, 100f)
        
        // If target SOC would be less than current SOC, adjust current SOC downward
        if (clampedSoc < _currentSOC.value) {
            _currentSOC.value = clampedSoc
            preferences.edit().putFloat("currentSOC", clampedSoc).apply()
        }
        
        _targetSOC.value = clampedSoc
        preferences.edit().putFloat("targetSOC", clampedSoc).apply()
    }
    
    enum class SOCValidationError {
        CURRENT_EXCEEDS_TARGET,
        TARGET_TOO_CLOSE
    }
    
    // Get validation error type for current SOC state
    fun getSOCValidationError(): SOCValidationError? {
        return when {
            _currentSOC.value > _targetSOC.value -> SOCValidationError.CURRENT_EXCEEDS_TARGET
            _targetSOC.value - _currentSOC.value < 1f -> SOCValidationError.TARGET_TOO_CLOSE
            else -> null
        }
    }

    private companion object {
        const val AUTO_CAR_READ_INTERVAL_MS = 60_000L
    }
}
