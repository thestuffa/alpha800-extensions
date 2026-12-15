# Headwind

Shows where the wind blows relative to your direction of travel, and warns you before rain. APK:
`alpha800-headwind`.

<img src="docs/ride-page.png" width="240" alt="Ride page with the Headwind arrow, wind gusts and air temperature">
<img src="docs/settings.png" width="240" alt="Headwind screen: rain alert and field colours">

## What it adds

- **Headwind arrow** (graphical): points where the wind is blowing relative to your heading. Down is a headwind
  (red), up is a tailwind (green). Next to it: wind speed, the headwind or tailwind component, and the
  temperature. Before you've moved far enough for a heading, the arrow is drawn relative to north, with an N at
  the top.
- **Headwind**, **Wind speed**, **Wind gusts** and **Air temperature** (numeric).
- **Rain forecast** (graphical): when rain starts or stops where you are ("Rain in 25 min", "Raining", "Dry for
  5 h"), how heavy it is and its chance, and bars for each 15 minutes of the next 2 hours.
- **Rain in** (numeric): minutes until rain is forecast, 0 while it rains.
- **Rain alert:** once during a ride when rain is due within 30 minutes or has started, short: "🌧️ 10 min"
  with "light · 89%", or "🌧️ Now" with "stops in 40 min". It warns again only after the forecast has been dry, or rain an hour
  away. Turn it off on the extension's screen.

## Permissions

In **Extensions → Ride extensions → Headwind**, allow *ride location*, *rider profile*, *network requests*,
*writing FIT developer data* and *alerts, sounds and notifications* (at the end of the list).

The bike computer keeps an extension running for the whole ride only while one of its fields is on screen, or
if it writes FIT data. So the rain alert needs *writing FIT developer data*: Headwind writes wind speed, headwind,
air temperature and rain rate into the ride's FIT file as developer fields, and a `rain_in` event with each alert.

## How it works

- **Weather:** current conditions from [Open-Meteo](https://open-meteo.com), every 15 minutes or 3 km, over Wi-Fi
  or the phone link. Your position is rounded to about 1 km before it's sent.
- **Rain:** the same request asks for precipitation in 15-minute steps for the next 6 hours and the hourly chance
  of rain. Rain means 0.3 mm/h or more. Light is under 2.5 mm/h, heavy from 7.6 mm/h.
- **Heading:** the GPS course while moving, otherwise the bearing between fixes at least 15 m apart.
- Weather appears once a ride starts, because the bike computer shares your location only during a ride. The last
  result is kept for the next start.

## Credits

- Weather data by [Open-Meteo.com](https://open-meteo.com/), under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- The idea comes from [karoo-headwind](https://github.com/timklge/karoo-headwind) for Hammerhead Karoo. The code
  here is written from scratch.
