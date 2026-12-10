package com.evchargecalculator.android

import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.evchargecalculator.android.ui.theme.EVChargeCalculatorTheme
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settingsManager: SettingsManager = viewModel()
            val selectedLanguage = settingsManager.appLanguage.value
            val context = LocalContext.current

            val targetLocale = remember(selectedLanguage) {
                val locale = if (selectedLanguage.isEmpty()) {
                    // Not Locale.getDefault(): it is overridden below once a language was chosen
                    Resources.getSystem().configuration.locales[0]
                } else {
                    Locale.forLanguageTag(selectedLanguage)
                }
                // Number formatting with String.format uses the default locale; keep it in step
                // with the app language so decimal separators match the translated texts.
                Locale.setDefault(locale)
                locale
            }

            val localizedContext = remember(targetLocale, context) {
                val config = Configuration(context.resources.configuration)
                config.setLocale(targetLocale)
                config.setLayoutDirection(targetLocale)
                context.createConfigurationContext(config)
            }

            val localizedConfig = remember(targetLocale) {
                Configuration(context.resources.configuration).apply {
                    setLocale(targetLocale)
                    setLayoutDirection(targetLocale)
                }
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfig
            ) {
                EVChargeCalculatorTheme {
                    // The background also fills the area behind the status and navigation bars.
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Box(modifier = Modifier.safeDrawingPadding()) {
                            EVChargeCalculatorApp(settingsManager)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EVChargeCalculatorApp(settingsManager: SettingsManager = viewModel()) {
    var currentScreen by remember { mutableStateOf("main") }
    var statusReturnsTo by remember { mutableStateOf("main") }
    
    when (currentScreen) {
        "main" -> {
            MainScreen(
                onSettingsClick = { currentScreen = "settings" },
                onStatusClick = { statusReturnsTo = "main"; currentScreen = "status" },
                settingsManager = settingsManager
            )
        }
        "settings" -> {
            SettingsScreen(
                settingsManager = settingsManager,
                onDismiss = { currentScreen = "main" },
                onStatusClick = { statusReturnsTo = "settings"; currentScreen = "status" }
            )
        }
        "status" -> {
            VehicleStatusScreen(
                settingsManager = settingsManager,
                onBack = { currentScreen = statusReturnsTo }
            )
        }
    }
}
