# Ride Safety

Crash alerts, live tracking and a bike alarm for someone you trust. APK: `alpha800-safety`.

Messages go to your contact through [ntfy](https://ntfy.sh), a free notification service with apps for Android
and iPhone: no account and no SIM needed. They go out over Wi-Fi or over the phone link (XCADEY Connect), and
wait to be sent while there's no connection.

## Setting up your contact

Open **Ride Safety** on the bike computer. Your contact scans the QR code (or you send them the link under it).
The page it opens shows your ride on a map and explains how to get the alerts on their phone with the ntfy app.
**Send test message** checks that it arrives. **New link** makes a new one; the old link stops working.

Anyone who has the link can follow your rides, so share it only with people you trust. The link is long and
random, so it can't be guessed.

## What it does

- **Crash alerts**: after a hard impact (or the bike falling on its side) while riding, followed by no
  movement for 15 s, the bike computer beeps and counts down 60 s. Ride on or press **I'm OK** to cancel;
  otherwise your contact gets an urgent message with the time, your position on a map, the live map link and
  the bike computer's battery. Pausing the ride by hand also cancels. If you press **I'm OK** after it was
  sent, your contact gets "I'm OK". The alert is also marked in the ride's FIT file (`crash_alert_g`, the
  impact in g). **Crash sensitivity**: Low (7 g), Medium (5 g), High (3.5 g).
- **Live tracking**: "Ride started" with the link when a ride starts, then your position every 30 s or 150 m,
  sent every 3 minutes (every minute after an alert), and "Ride finished" with where you ended.
- **Bike alarm**: press **Bike alarm** while stopped (with the ride paused or still recording). From then on,
  moving or tilting the bike sounds the alarm and sends your contact an urgent "Bike moved" with its position,
  then its position every minute for 15 minutes. Press **Bike alarm** again, or resume the ride after a manual
  pause, to turn it off.
- **Ride Safety** field (graphical): live tracking and when it last sent, the countdown during a crash alert
  (red), the bike alarm, or what's wrong ("Not connected", "No location").

**I'm OK** and **Bike alarm** are extension shortcuts: put them on bonus buttons in **Extensions → Ride
extensions → Extension shortcuts**.

## Permissions

In **Extensions → Ride extensions → Ride Safety**, allow *live metrics, laps and ride page*, *writing FIT
developer data*, *ride location*, *network* and *alerts, sounds and notifications* (at the end of the list).
The shortcuts need **Extension shortcuts** to be allowed too.

FIT writing keeps the extension running for the whole ride, so it watches for crashes while its field is off
screen.

## Limits

- It is no substitute for a dedicated emergency device: no SMS or calls, and messages need Wi-Fi or the phone
  link. Without a connection they wait, alerts first, and are sent when one comes back, also after the ride.
- With XCADEY's **Auto turn off Wi-Fi** on, XCADEY turns Wi-Fi off when a ride starts, so during the
  ride messages only go out through the phone link (XCADEY Connect). Without it, they are sent when Wi-Fi comes
  back on after the ride.
- The countdown beeps only with **Settings → System → Sound** on; the screen says so when it's off.
- ntfy.sh keeps messages for 12 hours and limits how many an anonymous sender may send per day; tracking is
  sent in batches to stay well under it.
- Crash detection uses the bike computer's accelerometer, so it detects the bike crashing, not the rider: a
  crash where the bike keeps rolling, or a crash while walking the bike, isn't detected.

## How it works

- An impact counts only when the bike was moving in the 5 s before. Then, if the bike stops within 15 s and
  stays stopped for 15 s, the countdown starts. Hard landings that you ride away from are ignored.
- A tip-over is the bike lying more than 55° off how it stood while riding, within 20 s of moving, for 5 s.
- The bike alarm waits 3 s after you press it, then compares with how the bike stood: 5 shakes within a
  second, or tilting it more than 12°, sound it. Again at most once a minute.
- Messages wait in a file. During the ride they go through XCADEY; what's left when XCADEY stops the
  extension after the ride is sent by the app itself (Android's job scheduler, with the `INTERNET` permission)
  once the bike computer is online, unless *network* is switched off for the extension.
- The tracking page (`installer/track/`) reads the messages straight from ntfy.sh in the browser. The link's
  topic is after the `#`, which browsers don't send to the page's server. It shows the latest ride, and an alert
  until "I'm OK", a new ride or the end of the ride.
- Map on the tracking page: © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, drawn with
  [Leaflet](https://leafletjs.com). QR codes by [QR Code generator](https://www.nayuki.io/page/qr-code-generator-library) (MIT).
