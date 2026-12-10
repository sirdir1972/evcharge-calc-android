# Changelog

All notable changes to this project will be documented in this file.

## [1.3.1] - 2026-12-10 (versionCode 6)

- Vehicle status page (info button next to the car's charge level and next to the vehicle in Settings): battery and charging, mileage, charge mode, locks, tyre pressure, climate, location and vehicle details. Only values the car actually reports are shown.
- The app background now also fills the area behind the status and navigation bars, so their icons are readable in dark mode.
- Vehicle names saved by 1.3 no longer end in “ · ” when the car has no registration number.
- Reads the car's charge level (at most once a minute) and the charger limit again whenever the app returns to the foreground. A manually entered charge level is kept unless the car reports a new value.
- Remove the deprecated status bar colour call and update androidx.activity to 1.10.1 (Play Console edge-to-edge warnings).
- New app icon: a charge gauge with a lightning bolt, as an adaptive icon with a monochrome layer for themed icons.

## [1.3] - 2026-12-09 (versionCode 5)

- Optional My Renault sign-in in Settings: reads the current charge level from the car on app start or on demand. The value can still be changed manually. Only an encrypted login token is stored, never the password, and it is excluded from backups.
- Ship all translations in the app bundle so the in-app language picker works for Play Store installs.
- Add missing translations for go-e charger limit messages.
- Clearer charger limit texts: “Currently set on charger” with a reload button, and the calculated value on the “Set … kWh limit” button. Limits are sent to 0.01 kWh, matching the displayed value.
- SOC sliders snap to whole percent, so the calculation matches the shown values and presets.
- go-e connection status is translated.
- Numbers use the decimal separator of the selected app language, and the keyboard is told that language.
- Release builds are shrunk with R8 (app bundle about 2.9 MB instead of 10.7 MB).
- Debug builds install next to the Play Store version as “EV Charge (Debug)”.

## [1.2] (versionCode 4)

- Display the configured go-e Charger energy limit when opening the calculator.
- Verify each energy-limit update against the charger’s reported value and retry up to twice if it cannot be confirmed.
- Load release signing credentials from a local, ignored file.

## [1.1] - 2026-08-13 (versionCode 3)

### Added
- **Multi-language Support (9 Languages):**
  - Added full native translations for English, German (Deutsch), French (Français), Dutch (Nederlands), Spanish (Español), Italian (Italiano), Norwegian (Norsk Bokmål), Swedish (Svenska), and Portuguese (Português).
  - Added an in-app **Language Selector** in the Settings screen defaulting to the system language, allowing users to override the app language on the fly.
  - Added dynamic Compose runtime configuration switching (`CompositionLocalProvider`).
- **Enhanced Number Parsing for European Locales:**
  - Support for both comma (`,`) and decimal point (`.`) input formatting across all numeric fields (SOC, battery capacity, SOH, and charge losses).

### Changed
- **Compact Single-Screen UI:**
  - Streamlined the Main Screen layout to fit entirely on a single screen without requiring scrolling.
  - Relocated Quick Presets (`80%`, `90%`, `100%`) directly below the Target Charge slider with active-state visual indicators.
  - Preserved full-sized (48dp+) touch targets and large input text fields for optimal one-handed thumb ergonomics.
  - Prominent Result Hero card showing required energy in kWh, SOC delta badge, and loss calculations.
- **Edge-to-Edge and Navigation Bar Inset Handling:**
  - Configured `enableEdgeToEdge()` with proper `safeDrawingPadding()` to ensure bottom controls are never obscured by system navigation bars.
- **Target & Compile SDK:**
  - Updated `compileSdk` and `targetSdk` to API Level 36 (Android 16).
- **Charger IP Input Usability:**
  - Configured IP address input keyboard to `KeyboardType.Uri` so the period (`.`) key is always readily available.

---

## [1.0] - 2026-08-11 (versionCode 2)

### Added
- Privacy Policy document and Play Store compliance assets.
- Target SDK updated to Android 15 (API 35).
- Constraint validation and automatic adjustment for SOC inputs.
- go-eCharger HTTP API integration and energy limit automation.
