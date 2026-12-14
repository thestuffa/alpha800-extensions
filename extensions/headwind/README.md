# Headwind

Shows where the wind blows relative to your direction of travel. APK: `alpha800-headwind`.

<img src="docs/ride-page.png" width="240" alt="Ride page with the Headwind arrow, wind gusts and air temperature">
<img src="docs/settings.png" width="240" alt="Headwind settings screen with a preview">

## What it adds

- **Headwind arrow** (graphical): points where the wind is blowing relative to your heading. Down is a headwind
  (red), up is a tailwind (green). Next to it: wind speed, the headwind or tailwind component, and the
  temperature. Before you've moved far enough for a heading, the arrow is drawn relative to north, with an N at
  the top.
- **Headwind**, **Wind speed**, **Wind gusts** and **Air temperature** (numeric).

## Permissions

In **Extensions → Ride extensions → Headwind**, allow *ride location*, *rider profile* and *network requests*.

## How it works

- **Weather:** current conditions from [Open-Meteo](https://open-meteo.com), every 15 minutes or 3 km, over Wi-Fi
  or the phone link. Your position is rounded to about 1 km before it's sent.
- **Heading:** the GPS course while moving, otherwise the bearing between fixes at least 15 m apart.
- Weather appears once a ride starts, because the bike computer shares your location only during a ride. The last
  result is kept for the next start.

## Credits

- Weather data by [Open-Meteo.com](https://open-meteo.com/), under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- The idea comes from [karoo-headwind](https://github.com/timklge/karoo-headwind) for Hammerhead Karoo. The code
  here is written from scratch.
