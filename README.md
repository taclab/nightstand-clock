# Nightstand Clock

A bedside clock screensaver for [Kiosk Satellite](https://github.com/jxlarrea/kiosk-satellite), inspired by the landscape "standby" mode of phones on a charger: a large clock on the left with a calendar, the weather or the date on the right, or a single clock across the whole screen. A red night mode keeps the room dark.

## Screenshots

### Echo Show 5

Captured at 960 × 480, the screen of the 1st and 2nd generation.

| | |
| --- | --- |
| ![Analog clock and calendar](docs/screenshots/analog-calendar.png) | ![Analog clock and weather](docs/screenshots/analog-weather.png) |
| Analog, Calendar | Analog, Weather |
| ![Round analog clock and calendar](docs/screenshots/round-calendar.png) | ![Round analog clock and date](docs/screenshots/round-date.png) |
| Analog round, Calendar (Monday first) | Analog round, Date (Français) |
| ![Digital clock and calendar](docs/screenshots/digital-calendar.png) | ![Digital clock and weather](docs/screenshots/digital-weather.png) |
| Digital, Calendar with custom colors | Digital, Weather (Français) |
| ![Full screen analog clock](docs/screenshots/full-analog.png) | ![Full screen digital clock](docs/screenshots/full-digital.png) |
| Full screen Analog with the next alarm | Full screen Digital with the date, the temperature and the next alarm |
| ![Analog clock and calendar at night](docs/screenshots/analog-calendar-night.png) | ![Full screen analog clock at night](docs/screenshots/full-analog-night.png) |
| Night mode | Night mode, full screen |

### Echo Show 8

Captured at 1280 × 800, the screen of the 1st and 2nd generation. The Date and calendar widget uses the extra height for a larger clock and a larger calendar.

| | |
| --- | --- |
| ![Analog clock with the date and the calendar](docs/screenshots/analog-date-calendar-show8.png) | ![Round analog clock with the date and the calendar](docs/screenshots/round-date-calendar-show8.png) |
| Analog, Date and calendar | Analog round, Date and calendar (Français) |

## Looks

| Layout | Clock | Beside it |
| --- | --- | --- |
| Clock and widget | **Analog**: square dial with 12, 3, 6 and 9 | **Calendar**: the month with today circled |
| | **Analog round**: circular dial with every hour | **Weather**: place, temperature, optionally feels like, condition, today's high and low |
| | **Digital**: large numbers in a ring of ticks that fill with the seconds | **Date**: weekday, day and month |
| | | **Date and calendar**: the day in large numbers above a small month |
| | | **None**: the clock alone, centered |
| Full screen clock | **Analog**: ticks out to the screen edges, the date inside the dial and the next alarm opposite it | |
| | **Digital**: large numbers with a column beside them: the date, the temperature and the next alarm | |

Portrait screens stack the clock above the widget.

## Use it

1. Install and enable the plugin (see [Installation](#installation)).
2. Choose **Nightstand Clock (Nightstand Clock)** under **Settings > Screensaver > Screensaver mode**, or in a screensaver schedule entry.
3. Adjust it from **Settings > Plugin Manager > Nightstand Clock**. Changes apply to the running screensaver right away.

Kiosk Satellite still decides when the screensaver starts and stops, its brightness, pixel shift and wake triggers.

## Settings

| Group | Setting | Meaning |
| --- | --- | --- |
| Layout | Layout | Clock and widget, or Full screen clock |
| | Clock | Analog, Analog round or Digital, beside a widget |
| | Widget | Calendar, Weather, Date, Date and calendar or None |
| | Full screen clock | Analog or Digital |
| Time and date | Show seconds | Second hand on analog clocks, the ring of seconds on the digital one |
| | Second hand | On analog clocks. Smooth at 60 fps is the most fluid sweep. Smooth at 30 fps is a touch less fluid and uses less processor. Ticking moves once a second, like a quartz watch, and uses almost nothing |
| | Time format | Automatic, 24-hour or 12-hour. Automatic follows the language, not Android's separate 12/24-hour switch |
| | Language | Month, weekday and weather names: Automatic (device), English, Français, Deutsch, Español, Italiano, Português, Nederlands |
| | First day of the week | Automatic, Monday, Sunday or Saturday |
| Colors | Main color | Hands, numbers, ticks and text. White by default |
| | Accent color | Month name, today and the date. Red by default |
| | Second hand color | Orange by default |
| | Background color | Black by default, best on OLED screens. Night mode always uses black |
| Weather | Weather entity | A Home Assistant `weather.*` entity for the Weather widget and the full screen digital clock |
| | Place name | Shown above the temperature. Empty uses the entity's name |
| | Feels like | The apparent temperature in the Weather widget, beside the condition icon under the temperature, when the entity's integration provides it. Off by default |
| Alarm | Next alarm entity | Empty by default, to show the kiosk's own alarms from **Settings > Alarms**, without Home Assistant. This needs Kiosk Satellite 2026.11.30 or newer. Older releases can use the kiosk's **Next alarm** sensor instead, which Kiosk Satellite adds to its ESPHome device in Home Assistant with **Expose kiosk entities** on. A chosen entity takes over from the kiosk's alarms. Only the full screen clocks show the alarm, when it rings within a day, including a snoozed one |
| Night mode | Night mode | Off, Always, Schedule, Room light sensor or Home Assistant entity |
| | Night starts at / ends at | Hours for Schedule, such as 22 to 7 |
| | Room light level | For Room light sensor, which reads the device's own sensor, or the Home Assistant sensor that **Adaptive brightness** follows in Kiosk Satellite 2026.11.37 or newer. Night starts at or below this level, 5 lx by default, up to 10000, and ends above 1.25 times it. To try it, type a level above the current reading. The **Read** button just below shows the current reading and where it comes from, and the plugin's status follows it. With no light level at all, the plugin's status says so and night mode stays off |
| | Night entity | Night while it is `on`, `true` or `below_horizon` (`sun.sun`). For a number, such as an illuminance sensor, night below the threshold. While the entity is unavailable, night mode keeps its last state |
| | Darkness threshold | For a numeric night entity. Night ends once the value climbs 10% above the threshold (at least 1), so a flickering sensor does not switch back and forth |
| | Night color | Everything is drawn in this color at night. Red by default |
| | Night brightness | Dims the clock further at night, in percent |

At night, the widgets and the At a Glance row that Kiosk Satellite draws over the clock take the night color too, dimmed like the clock, in every night mode. This needs Kiosk Satellite 2026.11.6 or newer.

## Data and permissions

The plugin declares three capabilities:

- `screensaver` to draw the clock and tint Kiosk Satellite's widgets over it at night.
- `host.read` to follow the weather entity, the night entity and the next alarm entity through Kiosk Satellite's own Home Assistant connection, to read the room's light level for the Room light sensor night mode, to follow the kiosk's own alarms, and to know when the screensaver shows so the night tint can be set again.
- `ha` to call `weather.get_forecasts` for today's high and low when the weather entity has no forecast attribute: every 30 minutes, or every 5 minutes while there is no entry for today, such as just after midnight. The high and the low disappear once their day is over.

It sends nothing anywhere else. The screensaver page has no network access. The Inter font is bundled under the SIL Open Font License (`assets/standby/fonts/OFL.txt`), and so are the digits of Archivo, at its widest, for the full screen analog dial (`assets/standby/fonts/OFL-Archivo.txt`).

## Tested on

- Echo Show 5 (1st and 2nd generation), 960 × 480, with Kiosk Satellite and SDK 1.
- Desktop Chrome at 960 × 480 and 480 × 960 for the screenshots, and at 1280 × 800, the screen of an Echo Show 8 (1st and 2nd generation), for the Date and calendar widget. Not yet tried on an Echo Show 8 itself.

The plugin needs Kiosk Satellite 2026.10.30 or newer. The page needs a WebView based on Chrome 79 or newer, for CSS `min()`. Older Android 7 devices that never updated their WebView may not lay it out correctly. Please include the device, the Kiosk Satellite version and the WebView version (**Settings > Apps > Android System WebView**) when reporting a problem, with the plugin's settings.

## Installation

Use the button below to open Nightstand Clock in your Kiosk Satellite and install it.

[![Install in Kiosk Satellite](https://kiosksatellite.com/img/badges/plugin-add.svg)](https://kiosksatellite.com/redirect/plugin/?repository=taclab/nightstand-clock)

### Manual

1. Open **Settings > Plugin Manager** in Kiosk Satellite and turn on **Enable Plugins**.
2. Choose **Add plugin**, paste `https://github.com/taclab/nightstand-clock` and choose **Preview**.
3. Review the plugin and choose **Trust and install**, then enable it from its entry row.

### Local build

```sh
python3 tools/test.py
python3 tools/build.py
```

Then install `dist/nightstand-clock-<version>.zip` from **Plugin Manager > Developer Tools > Install from ZIP**. Building needs Python 3, JDK 17 or newer and an Android SDK with build-tools, as described in the [plugin SDK guide](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/main/docs/getting-started.md).

## Development

- `src/nightstand/clock/`: the plugin. It turns the settings and the Home Assistant readings into rendering options and republishes the screensaver only when they change.
- `assets/standby/`: the screensaver page. Everything is drawn in SVG and scales to any screen.
- `tests/NightstandClockTest.java`: settings, weather, forecast, alarms, night mode and the widget tint against a fake host.

To preview the page in a desktop browser, serve the repository (`python3 -m http.server`) and open `assets/standby/index.html#` followed by URL-encoded options, for example `#%7B%22clock%22%3A%22digital%22%7D` for `{"clock":"digital"}`.

## License

[Apache-2.0](LICENSE). The SDK in `sdk/` and the build tools in `tools/` come from the [Kiosk Satellite plugin template](https://github.com/jxlarrea/kiosk-satellite-plugins).
