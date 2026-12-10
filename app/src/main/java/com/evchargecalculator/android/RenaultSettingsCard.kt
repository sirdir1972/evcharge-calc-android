package com.evchargecalculator.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun RenaultSettingsCard(settingsManager: SettingsManager, onStatusClick: () -> Unit) {
    val account = settingsManager.renaultAccount.value
    val busy = settingsManager.renaultBusy.value
    val error = settingsManager.renaultError.value

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.renault_account),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.renault_account_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (account == null) {
                RenaultLoginForm(settingsManager, busy)
            } else {
                Text(
                    text = stringResource(R.string.renault_signed_in_as, account.email),
                    style = MaterialTheme.typography.bodyLarge
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (account.vehicles.size > 1) {
                            VehiclePicker(account) { settingsManager.selectRenaultVehicle(it) }
                        } else {
                            Text(
                                text = "${stringResource(R.string.renault_vehicle)}: ${account.selectedVehicle?.label ?: account.selectedVin}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = onStatusClick) {
                        Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.status_open))
                    }
                }
                OutlinedButton(
                    onClick = { settingsManager.renaultLogout() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.renault_logout))
                }
            }

            if (error != null) {
                Text(
                    text = renaultErrorText(error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun RenaultLoginForm(settingsManager: SettingsManager, busy: Boolean) {
    val defaultCountry = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]?.country
        ?.takeIf { it in RenaultApi.SUPPORTED_COUNTRIES } ?: "DE"
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var country by rememberSaveable { mutableStateOf(defaultCountry) }
    val canSubmit = !busy && email.isNotBlank() && password.isNotEmpty()
    val submit = {
        if (canSubmit) {
            settingsManager.renaultLogin(email, password, country)
            password = ""
        }
    }

    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        label = { Text(stringResource(R.string.renault_email)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text(stringResource(R.string.renault_password)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    CountryPicker(country) { country = it }
    Button(
        onClick = submit,
        enabled = canSubmit,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(stringResource(R.string.renault_login), fontWeight = FontWeight.SemiBold)
    }
    Text(
        text = stringResource(R.string.renault_privacy_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountryPicker(selected: String, onSelect: (String) -> Unit) {
    val displayLocale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()
    fun name(code: String) = Locale("", code).getDisplayCountry(displayLocale)
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = name(selected),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.renault_country)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            RenaultApi.SUPPORTED_COUNTRIES.sortedBy { name(it) }.forEach { code ->
                DropdownMenuItem(
                    text = { Text(name(code)) },
                    onClick = {
                        onSelect(code)
                        expanded = false
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VehiclePicker(account: RenaultAccount, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = account.selectedVehicle?.label ?: account.selectedVin,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.renault_vehicle)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            account.vehicles.forEach { vehicle ->
                DropdownMenuItem(
                    text = {
                        Text(
                            vehicle.label,
                            fontWeight = if (vehicle.vin == account.selectedVin) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        onSelect(vehicle.vin)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun renaultErrorText(error: RenaultException): String = when (error.kind) {
    RenaultException.Kind.INVALID_CREDENTIALS -> stringResource(R.string.renault_error_credentials)
    RenaultException.Kind.SESSION_EXPIRED -> stringResource(R.string.renault_error_session)
    RenaultException.Kind.NETWORK -> stringResource(R.string.renault_error_network)
    RenaultException.Kind.NO_VEHICLE -> stringResource(R.string.renault_error_no_vehicle)
    RenaultException.Kind.API -> stringResource(R.string.renault_error_api, error.message ?: "?")
}

/** One line under the current charge: what the car reported, with a button to read it again. */
@Composable
fun CarSocStatus(settingsManager: SettingsManager, onStatusClick: () -> Unit) {
    val busy = settingsManager.renaultBusy.value
    val battery = settingsManager.carBattery.value
    val error = settingsManager.renaultError.value
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val (text, color) = when {
            busy -> stringResource(R.string.renault_soc_loading) to MaterialTheme.colorScheme.onSurfaceVariant
            error != null -> renaultErrorText(error) to MaterialTheme.colorScheme.error
            battery != null -> {
                val time = formatCarTimestamp(battery.timestamp, locale)
                val value = if (time == null) {
                    stringResource(R.string.renault_soc_from_car, battery.level)
                } else {
                    stringResource(R.string.renault_soc_from_car_at, battery.level, time)
                }
                value to MaterialTheme.colorScheme.onSurfaceVariant
            }
            else -> stringResource(R.string.renault_refresh) to MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onStatusClick) {
            Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.status_open))
        }
        IconButton(onClick = { settingsManager.readCarSoc() }, enabled = !busy) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.renault_refresh)
                )
            }
        }
    }
}

/** Formats the car's ISO-8601 timestamp for display; null if it cannot be parsed. */
fun formatCarTimestamp(timestamp: String?, locale: Locale): String? {
    if (timestamp.isNullOrBlank()) return null
    val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX")
    val date = patterns.firstNotNullOfOrNull { pattern ->
        runCatching { SimpleDateFormat(pattern, Locale.US).parse(timestamp) }.getOrNull()
    } ?: return null
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(date)
}
