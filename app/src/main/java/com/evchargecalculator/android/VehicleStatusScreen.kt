package com.evchargecalculator.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Everything the car reports, grouped in sections; values the car did not send are left out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleStatusScreen(settingsManager: SettingsManager, onBack: () -> Unit) {
    val status = settingsManager.vehicleStatus.value
    val busy = settingsManager.vehicleStatusBusy.value
    val error = settingsManager.vehicleStatusError.value
    val account = settingsManager.renaultAccount.value
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()

    BackHandler(onBack = onBack)
    LaunchedEffect(account?.selectedVin) { settingsManager.readVehicleStatus() }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(stringResource(R.string.status_title), fontWeight = FontWeight.Bold)
                    account?.selectedVehicle?.label?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                IconButton(onClick = { settingsManager.readVehicleStatus() }, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.status_loading))
                    }
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (error != null) {
                Text(
                    renaultErrorText(error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (status == null) {
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                return@Column
            }

            val sections = statusSections(status, locale)
            if (sections.isEmpty()) {
                Text(
                    stringResource(R.string.status_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(24.dp)
                )
            }
            sections.forEach { StatusCard(it) }
        }
    }
}

private class StatusRow(val label: String, val value: String)
private class StatusSection(val title: String, val rows: List<StatusRow>, val mapUri: Uri? = null)

@Composable
private fun statusSections(status: RenaultVehicleStatus, locale: Locale): List<StatusSection> {
    val sections = mutableListOf<StatusSection>()
    fun rows(vararg rows: StatusRow?) = rows.filterNotNull()
    @Composable fun row(labelRes: Int, value: String?) = value?.let { StatusRow(stringResource(labelRes), it) }
    fun number(format: String, value: Double?) = value?.let { String.format(locale, format, it) }

    status.battery?.let { b ->
        val power = b.num("chargingInstantaneousPower")?.takeIf { it > 0 }?.let { if (it > 100) it / 1000 else it }
        sections += StatusSection(
            stringResource(R.string.status_section_battery),
            rows(
                row(R.string.status_level, b.num("batteryLevel")?.let { "${it.roundToInt()} %" }),
                row(R.string.status_range, b.num("batteryAutonomy")?.let { "${it.roundToInt()} km" }),
                row(R.string.status_energy, number("%.1f kWh", b.num("batteryAvailableEnergy")?.takeIf { it > 0 })),
                row(R.string.status_capacity, number("%.1f kWh", b.num("batteryCapacity")?.takeIf { it > 0 })),
                row(R.string.status_battery_temp, temperature(b.num("batteryTemperature"), locale)),
                row(R.string.status_plug, plugText(b.num("plugStatus"))),
                row(R.string.status_charging, chargingText(b.num("chargingStatus"))),
                row(R.string.status_remaining, b.num("chargingRemainingTime")?.takeIf { it > 0 }?.let {
                    val minutes = it.roundToInt()
                    String.format(locale, "%d:%02d h", minutes / 60, minutes % 60)
                }),
                row(R.string.status_power, number("%.1f kW", power)),
                row(R.string.status_data_from, formatCarTimestamp(b.str("timestamp"), locale))
            )
        )
    }

    val vehicleRows = rows(
        row(R.string.status_mileage, status.cockpit?.num("totalMileage")?.takeIf { it > 0 }?.let {
            String.format(locale, "%,d km", it.roundToInt())
        }),
        row(R.string.status_charge_mode, status.chargeMode?.str("chargeMode")?.let { chargeModeText(it) }),
        row(R.string.status_lock, status.lock?.str("lockStatus")?.let { lockText(it) }),
        row(R.string.status_tyres_front, tyres(status.pressure, "flPressure", "frPressure", locale)),
        row(R.string.status_tyres_rear, tyres(status.pressure, "rlPressure", "rrPressure", locale))
    )
    if (vehicleRows.isNotEmpty()) sections += StatusSection(stringResource(R.string.status_section_vehicle), vehicleRows)

    status.hvac?.let { h ->
        val hvacRows = rows(
            row(R.string.status_outside_temp, temperature(h.num("externalTemperature"), locale)),
            row(R.string.status_hvac, h.str("hvacStatus")?.let { onOffText(it) }),
            row(R.string.status_hvac_threshold, h.num("socThreshold")?.let { "${it.roundToInt()} %" }),
            row(R.string.status_hvac_next, formatCarTimestamp(h.str("nextHvacStartDate"), locale)),
            row(R.string.status_data_from, formatCarTimestamp(h.str("lastUpdateTime"), locale))
        )
        // A timestamp alone is not worth a section.
        if (hvacRows.any { it.label != stringResource(R.string.status_data_from) }) {
            sections += StatusSection(stringResource(R.string.status_section_climate), hvacRows)
        }
    }

    status.location?.let { l ->
        val lat = l.num("gpsLatitude")
        val lon = l.num("gpsLongitude")
        if (lat != null && lon != null) {
            sections += StatusSection(
                stringResource(R.string.status_section_location),
                rows(
                    StatusRow(stringResource(R.string.status_position), String.format(Locale.US, "%.5f, %.5f", lat, lon)),
                    row(R.string.status_data_from, formatCarTimestamp(l.str("lastUpdateTime"), locale))
                ),
                mapUri = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", lat, lon, lat, lon))
            )
        }
    }

    status.details?.let { d ->
        val detailRows = rows(
            row(R.string.status_model, d.obj("model")?.str("label")),
            row(R.string.status_version, d.obj("version")?.str("label")),
            row(R.string.status_battery_type, batteryText(d)),
            row(R.string.status_plate, d.str("registrationNumber")),
            row(R.string.status_first_registration, formatDate(d.str("firstRegistrationDate") ?: d.str("registrationDate"), locale)),
            row(R.string.status_vin, d.str("vin"))
        )
        if (detailRows.isNotEmpty()) sections += StatusSection(stringResource(R.string.status_section_details), detailRows)
    }
    return sections
}

@Composable
private fun StatusCard(section: StatusSection) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                section.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            section.rows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        row.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Text(
                        row.value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            section.mapUri?.let { uri ->
                TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: ActivityNotFoundException) {
                        // No map app installed; the coordinates are still shown.
                    }
                }) {
                    Text(stringResource(R.string.status_open_map))
                }
            }
        }
    }
}

private fun temperature(value: Double?, locale: Locale): String? = value?.let {
    if (abs(it - it.roundToInt()) < 0.05) "${it.roundToInt()} °C" else String.format(locale, "%.1f °C", it)
}

private fun tyres(pressure: JsonObject?, left: String, right: String, locale: Locale): String? {
    // Reported in mbar; 0 or missing means the sensor sent nothing.
    val l = pressure?.num(left)?.takeIf { it > 0 } ?: return null
    val r = pressure.num(right)?.takeIf { it > 0 } ?: return null
    return String.format(locale, "%.1f | %.1f bar", l / 1000, r / 1000)
}

@Composable
private fun plugText(value: Double?): String? = when (value?.roundToInt()) {
    null -> null
    0 -> stringResource(R.string.plug_unplugged)
    -1 -> stringResource(R.string.plug_error)
    else -> stringResource(R.string.plug_plugged)
}

@Composable
private fun chargingText(value: Double?): String? {
    val v = value ?: return null
    fun near(x: Double) = abs(v - x) < 0.01
    return when {
        near(1.0) -> stringResource(R.string.charging_active)
        near(0.0) -> stringResource(R.string.charging_no)
        near(0.1) -> stringResource(R.string.charging_waiting_planned)
        near(0.2) -> stringResource(R.string.charging_ended)
        near(0.3) -> stringResource(R.string.charging_waiting_current)
        near(0.4) -> stringResource(R.string.charging_flap_open)
        near(-1.0) -> stringResource(R.string.charging_error)
        else -> null
    }
}

@Composable
private fun chargeModeText(value: String): String = when (value.lowercase(Locale.ROOT)) {
    "always", "always_charging" -> stringResource(R.string.charge_mode_always)
    "schedule_mode", "scheduled", "scheduled_charging" -> stringResource(R.string.charge_mode_scheduled)
    else -> value
}

@Composable
private fun lockText(value: String): String = when (value.lowercase(Locale.ROOT)) {
    "locked" -> stringResource(R.string.lock_locked)
    "unlocked" -> stringResource(R.string.lock_unlocked)
    else -> value
}

@Composable
private fun onOffText(value: String): String = when (value.lowercase(Locale.ROOT)) {
    "on" -> stringResource(R.string.state_on)
    "off" -> stringResource(R.string.state_off)
    else -> value
}

/**
 * Battery code (e.g. "BT4MR1") plus the capacity from the vehicle's configuration codes
 * (e.g. "026KWH" in `vcd`) when present. Renault does not document the codes themselves.
 */
private fun batteryText(details: JsonObject): String? {
    val battery = details.obj("battery")
    val code = battery?.str("code") ?: battery?.str("label")?.removeSuffix(" BATTERY")
    val kwh = details.str("vcd")?.split("/")
        ?.firstNotNullOfOrNull { Regex("""^0*(\d+)KWH$""").find(it)?.groupValues?.get(1) }
    return when {
        code != null && kwh != null -> "$kwh kWh ($code)"
        kwh != null -> "$kwh kWh"
        else -> code
    }
}

/** Date only, for values like "2014-06-30" or a full ISO timestamp. */
private fun formatDate(value: String?, locale: Locale): String? {
    if (value.isNullOrBlank()) return null
    val date = runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(value.take(10)) }.getOrNull()
        ?: return value
    return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(date)
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

private fun JsonObject.num(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
