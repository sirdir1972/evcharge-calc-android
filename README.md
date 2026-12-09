# EVCharge Calc (Android)

A lightweight mobile app to calculate EV charging energy requirements, built for electric vehicle owners whose cars lack built-in charge-limiting features.

## Why This App?

Many EVs (and older or basic models) do not allow setting a target charge level directly in the vehicle (e.g. stopping at 80% to preserve battery health).

If you need to configure your charging station or timer to stop at a specific amount, this app estimates the energy (kWh) required to reach your target State of Charge (SOC), taking battery degradation and charging losses into account.

## Features

- **SOC Input**: Set current and target SOC via sliders or direct numeric input.
- **Accurate Calculation**: Factors in usable battery capacity (kWh), State of Health (SOH degradation), and charging efficiency losses.
- **Quick Presets**: One-tap buttons for common target levels (Daily 80%, Top Up 90%, Road Trip 100%).
- **go-e Charger Integration**: Read the wallbox’s configured energy limit and send the calculated limit over the local HTTP API.
- **Renault Account (optional)**: Sign in with My Renault to read the car’s current charge level instead of entering it. This uses Renault’s unofficial API and may stop working without notice.
- **Persistent Settings**: Saves battery parameters and charger configuration locally.

## go-e Charger setup

1. Enable the local HTTP API v2 in the go-e app. The phone must be able to reach the charger on the local network.
2. Enable go-e Charger integration in EVCharge Calc settings and enter the charger’s IP address. Use **Test** to check the connection.
3. Open the calculator to see the wallbox’s current energy limit in kWh. The app also shows when the limit is disabled or unavailable.
4. Choose the current and target charge levels and tap **Set Energy Limit**. The app sends the calculated limit in Wh, then reads it back. If it cannot confirm the requested value, it retries up to twice. The calculator shows the value reported by the charger and whether the update was confirmed.

See the [go-e local HTTP API documentation](https://github.com/goecharger/go-eCharger-API-v2/blob/main/http-en.md).

## Building on Android

With JDK 21 and Android SDK 36 installed, run `./gradlew testDebugUnitTest assembleDebug`. Debug builds need no release signing configuration.

For a signed release, create a local `keystore.properties` in the repository root with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. The keystore path can be absolute or relative to the repository root. Run `./gradlew bundleRelease` to build the app bundle.

## Platforms

- **Android**: Native Jetpack Compose & Material 3 ([evcharge-calc-android](https://github.com/sirdir1972/evcharge-calc-android))
- **iOS**: Native SwiftUI ([evcharge-calc-ios](https://github.com/sirdir1972/evcharge-calc-ios))

## License

MIT
