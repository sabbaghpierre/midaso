# Midaso

Live Bitcoin, gold and Ethereum prices in USD on your Android home screen. A resizable widget built with Jetpack Glance.

<img src="screenshots/medium.png" width="480" alt="Midaso widget at 4x2 showing Bitcoin and gold prices with charts">

## Features

- Resizable from 1×1 to 4×3. The layout adapts to the size you pick.
- Price, change and chart for 1D, 1W, 1M or 1Y
- Refreshes every 15 minutes, or tap to refresh
- Optional Ethereum
- No ads, no tracking, no account, no API key

## Screenshots

| 4×3 with Ethereum | 2×2 | 4×1 |
|---|---|---|
| <img src="screenshots/large-eth.png" width="300" alt="4x3 widget with Bitcoin, gold and Ethereum"> | <img src="screenshots/small.png" width="200" alt="2x2 widget"> | <img src="screenshots/wide.png" width="300" alt="4x1 widget"> |

## Install

Download the APK from [Releases](https://github.com/sabbaghpierre/midaso/releases/latest). Requires Android 12 or newer.

Or get automatic updates with Obtainium:

[<img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/sabbaghpierre/midaso)

Open the app once to add the widget or turn on Ethereum.

## Data

Prices come from Binance public market data. Gold is PAX Gold (PAXG), a token backed by one troy ounce of gold that tracks the spot price closely.

## Build

```sh
./gradlew :app:assembleRelease
```

Requires JDK 17 and the Android SDK.

## License

[MIT](LICENSE)
