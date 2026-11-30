// SPDX-License-Identifier: Apache-2.0
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.jxl.kiosk.plugins.PluginHost;
import nightstand.clock.NightstandClockPlugin;

public final class NightstandClockTest {
    /** Applies KS's real budget: a fifth publication within one second throws, which would disable the plugin. */
    static final class Host implements PluginHost {
        volatile Map<String, Object> options;
        volatile int publications;
        volatile int refused;
        final ArrayDeque<Long> recent = new ArrayDeque<>();
        final Set<String> subscriptions = new LinkedHashSet<>();
        final List<Map<String, Object>> calls = new ArrayList<>();
        CommandCallback pending;
        final List<String> commands = new ArrayList<>();
        CommandCallback light, alarms;
        int lightReads, alarmReads;
        /** What the plugin asked of KS for its widgets: "set #RRGGBB" or "clear". */
        final List<String> tints = new ArrayList<>();
        /** A Kiosk Satellite older than 2026.11.30, which refuses the alarm event. */
        boolean noAlarms;
        String setupState, setupMessage;
        String status;
        public synchronized void publishScreensaverAsset(String key, String title, String entry, Map<String, Object> data) {
            assert "standby".equals(key) && "Nightstand Clock".equals(title) && "standby/index.html".equals(entry);
            long now = System.currentTimeMillis();
            while (!recent.isEmpty() && now - recent.peekFirst() >= 1000) recent.pollFirst();
            if (recent.size() >= 4 && ++refused > 0) throw new IllegalStateException("Too many screensaver changes");
            recent.addLast(now);
            options = new HashMap<>(data); publications++;
        }
        public void subscribe(String event) {
            if (noAlarms && "alarm.state".equals(event)) throw new IllegalArgumentException("Unknown event alarm.state");
            subscriptions.add(event);
        }
        public void unsubscribe(String event) { subscriptions.remove(event); }
        public void haCall(Map<String, Object> message, CommandCallback callback) { calls.add(message); pending = callback; }
        public void executeCommand(String command, Map<String, Object> arguments, CommandCallback callback) {
            commands.add(command);
            if ("getLightLevel".equals(command)) { light = callback; lightReads++; }
            if ("getAlarmState".equals(command)) { alarms = callback; alarmReads++; }
            if ("setScreensaverTint".equals(command)) tints.add("set " + arguments.get("color"));
            if ("clearScreensaverTint".equals(command)) tints.add("clear");
        }
        String lastTint() { return tints.isEmpty() ? null : tints.get(tints.size() - 1); }
        public boolean setupResult(String run, String state, String message) { assert "run1".equals(run); setupState = state; setupMessage = message; return true; }
        public void status(String message, boolean error) { status = message; }
        public void showWindow(String title, String message, String button) {}
        public void hideWindow() {}
        public void log(String message) {}
        /** Let the plugin's deferred publication land, as it would between KS callbacks. */
        void settle() throws InterruptedException { Thread.sleep(1300); }
    }

    static Map<String, Object> snapshot(String state, Map<String, Object> attributes) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("status", "available");
        payload.put("state", state);
        payload.put("attributes", attributes);
        return payload;
    }

    static Map<String, Object> lightLevel(boolean present, Object lux) {
        Map<String, Object> level = new HashMap<>();
        level.put("present", present);
        level.put("lux", lux);
        level.put("live", lux != null);
        return level;
    }

    static Map<String, Object> reading(Object lux) {
        return Collections.singletonMap("lux", lux);
    }

    static Map<String, Object> lightLevel(boolean present, Object lux, String source) {
        Map<String, Object> level = lightLevel(present, lux);
        level.put("source", source);
        return level;
    }

    static Map<String, Object> reading(Object lux, String source) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("lux", lux);
        payload.put("source", source);
        return payload;
    }

    static Map<String, Object> alarmState(String phase, String next) {
        Map<String, Object> state = new HashMap<>();
        state.put("phase", phase);
        state.put("label", "");
        state.put("at", null);
        state.put("snoozedUntil", null);
        state.put("next", next);
        return state;
    }

    static Set<String> set(String... items) {
        return new LinkedHashSet<>(Arrays.asList(items));
    }

    static Map<String, Object> pressRead() {
        Map<String, Object> press = new HashMap<>();
        press.put("id", "readLight");
        press.put("run", "run1");
        return press;
    }

    static Map<String, Object> day(String date, Object high, Object low) {
        Map<String, Object> entry = new HashMap<>();
        entry.put("datetime", date + "T00:00:00+00:00");
        entry.put("temperature", high);
        entry.put("templow", low);
        return entry;
    }

    static Map<String, Object> forecastResponse(List<Map<String, Object>> days) {
        Map<String, Object> entity = new HashMap<>();
        entity.put("forecast", days);
        return Collections.singletonMap("response", Collections.singletonMap("weather.home", entity));
    }

    public static void main(String[] args) throws Exception {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        long now = System.currentTimeMillis();
        String today = iso.format(new Date(now)), tomorrow = iso.format(new Date(now + 24 * 3600 * 1000L));
        if (!today.equals(iso.format(new Date(now + 60_000)))) Thread.sleep(61_000); // Not across midnight.
        today = iso.format(new Date()); tomorrow = iso.format(new Date(System.currentTimeMillis() + 24 * 3600 * 1000L));

        Host host = new Host();
        NightstandClockPlugin plugin = new NightstandClockPlugin();
        Map<String, Object> settings = new HashMap<>();
        settings.put("layout", "Clock and widget"); settings.put("clockStyle", "Analog round"); settings.put("widget", "Calendar");
        settings.put("fullscreenStyle", "Analog"); settings.put("showSeconds", true); settings.put("timeFormat", "Automatic");
        settings.put("language", "Français"); settings.put("weekStart", "Monday"); settings.put("primaryColor", "#AABBCC");
        settings.put("accentColor", "nope"); settings.put("secondsColor", "#FF9F0A"); settings.put("backgroundColor", "#000000");
        settings.put("weatherEntity", "weather.home"); settings.put("weatherName", ""); settings.put("nightMode", "Off");
        settings.put("nightStart", 22); settings.put("nightEnd", 7); settings.put("nightEntity", "sensor.lux");
        settings.put("nightThreshold", 10); settings.put("nightColor", "#FF2A1F"); settings.put("nightBrightness", 70);

        // Calendar with nothing to follow.
        plugin.start(host, settings);
        assert host.publications == 1;
        assert "analog-round".equals(host.options.get("clock")) && "calendar".equals(host.options.get("widget"));
        assert "fr".equals(host.options.get("locale")) && "monday".equals(host.options.get("weekStart"));
        assert "#AABBCC".equals(host.options.get("primary")) && "#FF3B30".equals(host.options.get("accent"));
        // Only the screensaver's comings and goings, to tint KS's widgets at night.
        assert host.subscriptions.equals(set("screensaver.state")) : host.subscriptions;
        assert host.tints.isEmpty() : host.tints;
        assert "30".equals(host.options.get("secondHand")) : host.options.get("secondHand");

        // The second hand setting maps to the page's sweep.
        settings.put("secondHand", "Ticking");
        plugin.configure(settings);
        assert "tick".equals(host.options.get("secondHand"));
        settings.put("secondHand", "Smooth, 60 fps");
        plugin.configure(settings);
        host.settle();
        assert "60".equals(host.options.get("secondHand"));

        // The widget's name reaches the page in the form it expects.
        settings.put("widget", "Date and calendar");
        plugin.configure(settings);
        host.settle();
        assert "date-calendar".equals(host.options.get("widget")) : host.options.get("widget");
        settings.put("widget", "Calendar");
        plugin.configure(settings);
        host.settle();

        // Unchanged settings do not recreate the page.
        int published = host.publications;
        plugin.configure(settings);
        assert host.publications == published;

        // The weather widget follows its entity and asks for today's forecast when the entity has none.
        settings.put("widget", "Weather");
        plugin.configure(settings);
        assert host.subscriptions.equals(set("screensaver.state", "ha.entity.weather.home")) : host.subscriptions;
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("friendly_name", "Maison"); attributes.put("temperature", 19.4); attributes.put("temperature_unit", "°C");
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("cloudy", attributes));
        assert "Maison".equals(host.options.get("weatherPlace")) && "cloudy".equals(host.options.get("weatherCondition"));
        assert Double.valueOf(19.4).equals(host.options.get("weatherTemperature")) && host.options.get("weatherHigh") == null;
        assert host.calls.size() == 1 && "get_forecasts".equals(host.calls.get(0).get("service"));

        // A forecast that starts tomorrow has nothing for today.
        host.pending.onResult(true, forecastResponse(Arrays.asList(day(tomorrow, 25, 15))), null);
        host.settle();
        assert host.options.get("weatherHigh") == null && host.options.get("weatherDate") == null : host.options;

        // Today's entry is picked by its date, wherever it sits in the list.
        plugin.configure(new HashMap<String, Object>() {{ putAll(settings); put("weatherEntity", "weather.other"); }});
        plugin.configure(settings);
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("cloudy", attributes));
        assert host.calls.size() == 2;
        host.pending.onResult(true, forecastResponse(Arrays.asList(day("2001-01-01", 1, 0), day(today, 21, 12.5), day(tomorrow, 25, 15))), null);
        host.settle();
        assert Double.valueOf(21).equals(host.options.get("weatherHigh")) && Double.valueOf(12.5).equals(host.options.get("weatherLow"));
        assert today.equals(host.options.get("weatherDate"));
        assert host.status.contains("21° / 13°") : host.status;

        // A later update keeps the forecast without asking again.
        attributes.put("temperature", 20);
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("sunny", attributes));
        assert host.calls.size() == 2 && Double.valueOf(21).equals(host.options.get("weatherHigh"));

        // Older integrations put the forecast in the entity. Only today's entry counts.
        Map<String, Object> legacy = new HashMap<>(attributes);
        legacy.put("forecast", Arrays.asList(day(tomorrow, 30, 20)));
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("sunny", legacy));
        assert Double.valueOf(21).equals(host.options.get("weatherHigh")) : "A forecast for tomorrow replaced today's";

        // A place name replaces the entity's name.
        settings.put("weatherName", " Bath ");
        plugin.configure(settings);
        host.settle();
        assert "Bath".equals(host.options.get("weatherPlace"));

        // Feels like reaches the page only while it is on and the entity has an apparent temperature.
        attributes.put("apparent_temperature", 17.6);
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("sunny", attributes));
        host.settle();
        assert host.options.get("weatherFeelsLike") == null : "Feels like shows while it is off";
        settings.put("showFeelsLike", true);
        plugin.configure(settings);
        host.settle();
        assert Double.valueOf(17.6).equals(host.options.get("weatherFeelsLike")) : host.options;
        attributes.remove("apparent_temperature");
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("sunny", attributes));
        host.settle();
        assert host.options.get("weatherFeelsLike") == null : host.options;
        settings.remove("showFeelsLike");
        plugin.configure(settings);
        host.settle();

        // Night mode follows a numeric entity against the threshold.
        settings.put("nightMode", "Home Assistant entity");
        plugin.configure(settings);
        assert host.subscriptions.contains("ha.entity.sensor.lux");
        plugin.onEvent("ks.ha.entity.sensor.lux", snapshot("15", new HashMap<>()));
        host.settle();
        assert "entity".equals(host.options.get("night")) && Boolean.FALSE.equals(host.options.get("nightActive"));
        assert host.tints.isEmpty() : "Day mode tinted the widgets: " + host.tints;

        // Raising the threshold above the current reading turns night on without a new reading, and back.
        settings.put("nightThreshold", 20);
        plugin.configure(settings);
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        // KS's widgets take the night color, dimmed like the clock: #FF2A1F at 70% over black.
        assert "set #B31D16".equals(host.lastTint()) : host.tints;
        settings.put("nightThreshold", 10);
        plugin.configure(settings);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        assert "clear".equals(host.lastTint()) : host.tints;

        // KS drops the tint when the screensaver leaves. The plugin sets it again when the screensaver comes back,
        // and only then: a screensaver coming back in day mode asks for nothing.
        int tints = host.tints.size();
        plugin.onEvent("ks.screensaver.state", Collections.singletonMap("active", true));
        assert host.tints.size() == tints : host.tints;
        settings.put("nightThreshold", 20);
        plugin.configure(settings);
        host.settle();
        assert "set #B31D16".equals(host.lastTint()) : host.tints;
        tints = host.tints.size();
        plugin.configure(settings);
        assert host.tints.size() == tints : "An unchanged night asked for the tint again";
        plugin.onEvent("ks.screensaver.state", Collections.singletonMap("active", false));
        plugin.onEvent("ks.screensaver.state", Collections.singletonMap("active", true));
        assert host.tints.size() == tints + 1 && "set #B31D16".equals(host.lastTint()) : host.tints;
        settings.put("nightThreshold", 10);
        plugin.configure(settings);
        host.settle();
        assert "clear".equals(host.lastTint()) : host.tints;

        // Night holds until the reading climbs past the threshold plus a margin.
        plugin.onEvent("ks.ha.entity.sensor.lux", snapshot("9", new HashMap<>()));
        plugin.onEvent("ks.ha.entity.sensor.lux", snapshot("10.5", new HashMap<>()));
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));

        // An unavailable entity keeps the last answer.
        Map<String, Object> unavailable = snapshot("unavailable", new HashMap<>());
        unavailable.put("status", "unavailable");
        plugin.onEvent("ks.ha.entity.sensor.lux", unavailable);
        assert Boolean.TRUE.equals(host.options.get("nightActive"));

        // Many real changes in one second stay within KS's budget, and the last one still lands.
        for (int i = 0; i < 8; i++) plugin.onEvent("ks.ha.entity.sensor.lux", snapshot(i % 2 == 0 ? "500" : "1", new HashMap<>()));
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive")) : "The last reading, 1 lux, means night";
        assert host.refused == 0 : "The plugin went over KS's budget " + host.refused + " times";
        plugin.onEvent("ks.ha.entity.sensor.lux", snapshot("500", new HashMap<>()));
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));

        // The full screen analog clock drops the weather subscription. The digital one shows the temperature.
        settings.put("layout", "Full screen clock"); settings.put("fullscreenStyle", "Analog");
        plugin.configure(settings);
        host.settle();
        assert "full".equals(host.options.get("layout")) && "analog".equals(host.options.get("clock"));
        // Without a Next alarm entity, the full screen clocks follow the kiosk's own alarms.
        assert host.subscriptions.equals(set("screensaver.state", "ha.entity.sensor.lux", "alarm.state")) : host.subscriptions;
        assert host.alarmReads == 1 && host.status.contains("Waiting for the kiosk's alarms") : host.status;
        host.alarms.onResult(true, alarmState("idle", "2026-10-30T04:30:00Z"), null);
        host.settle();
        assert "2026-10-30T04:30:00Z".equals(host.options.get("alarm")) : host.options.get("alarm");
        assert host.status.contains("Next alarm: 2026-10-30T04:30:00Z") : host.status;
        // A snooze moves the next ring. Stopping the last alarm clears it.
        plugin.onEvent("ks.alarm.state", alarmState("snoozed", "2026-10-30T04:39:00Z"));
        host.settle();
        assert "2026-10-30T04:39:00Z".equals(host.options.get("alarm"));
        plugin.onEvent("ks.alarm.state", alarmState("idle", null));
        host.settle();
        assert host.options.get("alarm") == null && host.status.contains("No alarm set") : host.status;
        settings.put("fullscreenStyle", "Digital");
        plugin.configure(settings);
        host.settle();
        assert "digital".equals(host.options.get("clock"));
        assert host.subscriptions.contains("ha.entity.weather.home") : host.subscriptions;
        assert host.alarmReads == 1 : "Changing the clock read the alarms again";

        // The full screen clocks follow the kiosk's next alarm.
        settings.put("alarmEntity", "sensor.kiosk_next_alarm");
        plugin.configure(settings);
        assert host.subscriptions.contains("ha.entity.sensor.kiosk_next_alarm") : host.subscriptions;
        // An entity takes over from the kiosk's alarms, and a late event from them changes nothing.
        assert !host.subscriptions.contains("alarm.state") : host.subscriptions;
        plugin.onEvent("ks.alarm.state", alarmState("idle", "2026-10-30T04:30:00Z"));
        host.settle();
        assert host.options.get("alarm") == null : host.options.get("alarm");
        plugin.onEvent("ks.ha.entity.sensor.kiosk_next_alarm", snapshot("2026-10-30T05:30:00+00:00", new HashMap<>()));
        host.settle();
        assert "2026-10-30T05:30:00+00:00".equals(host.options.get("alarm")) : host.options.get("alarm");
        assert host.status.contains("Next alarm") : host.status;
        // Home Assistant restarting keeps the alarm. No alarm set clears it.
        Map<String, Object> gone = snapshot("unavailable", new HashMap<>());
        gone.put("status", "unavailable");
        plugin.onEvent("ks.ha.entity.sensor.kiosk_next_alarm", gone);
        assert "2026-10-30T05:30:00+00:00".equals(host.options.get("alarm"));
        plugin.onEvent("ks.ha.entity.sensor.kiosk_next_alarm", snapshot("unknown", new HashMap<>()));
        host.settle();
        assert host.options.get("alarm") == null && host.status.contains("No alarm set") : host.status;
        plugin.onEvent("ks.ha.entity.sensor.kiosk_next_alarm", snapshot("2026-10-31T06:00:00+00:00", new HashMap<>()));
        host.settle();
        assert "2026-10-31T06:00:00+00:00".equals(host.options.get("alarm"));
        settings.put("fullscreenStyle", "Analog");
        plugin.configure(settings);
        host.settle();
        assert "2026-10-31T06:00:00+00:00".equals(host.options.get("alarm")) : "The analog clock shows the alarm too";

        // The room light sensor replaces the night entity, and its first reading comes from getLightLevel.
        settings.put("nightLux", 5);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.settle();
        assert host.subscriptions.contains("device.light") && !host.subscriptions.contains("ha.entity.sensor.lux") : host.subscriptions;
        assert host.lightReads == 1 : host.commands;
        assert "entity".equals(host.options.get("night")) && Boolean.FALSE.equals(host.options.get("nightActive"));
        host.light.onResult(true, lightLevel(true, 3.0), null);
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        assert host.status.contains("Night mode on (3 lx)") : host.status;

        // A level far above any room turns night on straight away, which is how to try it out.
        plugin.onEvent("ks.device.light", reading(315));
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        assert host.status.contains("Night mode off (315 lx)") : host.status;

        // The Read button under the level shows the latest reading.
        plugin.onEvent("settings.button", pressRead());
        assert "success".equals(host.setupState) && "315 lx".equals(host.setupMessage) : host.setupMessage;
        settings.put("nightLux", 10000);
        plugin.configure(settings);
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        settings.put("nightLux", 5);
        plugin.configure(settings);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        plugin.onEvent("ks.device.light", reading(3));
        host.settle();

        // Night holds up to 1.25 times the threshold, 6.25 lx here. Day holds down to the threshold.
        plugin.onEvent("ks.device.light", reading(6.25));
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        plugin.onEvent("ks.device.light", reading(6.3));
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        plugin.onEvent("ks.device.light", reading(5.5));
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        plugin.onEvent("ks.device.light", reading(5));
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));

        // Readings that leave night mode as it is do not recreate the page.
        plugin.onEvent("ks.device.light", reading(500));
        host.settle();
        published = host.publications;
        plugin.onEvent("ks.device.light", reading(700));
        plugin.onEvent("ks.device.light", reading(900));
        host.settle();
        assert host.publications == published : "A reading recreated the page";
        assert host.status.contains("Night mode off (900 lx)") : host.status;

        // A reading that makes no sense changes nothing.
        plugin.onEvent("ks.device.light", reading("dark"));
        assert host.status.contains("Night mode off (900 lx)") : host.status;

        // Changing the level applies without a new reading, and back.
        plugin.onEvent("ks.device.light", reading(8));
        settings.put("nightLux", 10);
        plugin.configure(settings);
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        settings.put("nightLux", 5);
        plugin.configure(settings);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));

        // An unrelated change of settings does not read the sensor again.
        assert host.lightReads == 1 : host.commands;

        // Leaving the mode drops the subscription, and a late answer or reading does not bring night back.
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        host.settle();
        assert !host.subscriptions.contains("device.light") : host.subscriptions;
        assert "off".equals(host.options.get("night"));
        host.light.onResult(true, lightLevel(true, 1.0), null);
        plugin.onEvent("ks.device.light", reading(1));
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive")) : "A reading counted after the mode was left";

        // Back on the sensor, an answer that was already out of date loses to a newer reading.
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        assert host.lightReads == 2 : host.commands;
        plugin.onEvent("ks.device.light", reading(100));
        host.light.onResult(true, lightLevel(true, 1.0), null);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive")) : "An older answer replaced a newer reading";

        // A device without a sensor stays in day mode and says why. So does a sensor that has not spoken, or a failed read.
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.light.onResult(true, lightLevel(false, null), null);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        assert host.status.contains("no light sensor") : host.status;
        plugin.onEvent("settings.button", pressRead());
        assert "error".equals(host.setupState) && host.setupMessage.contains("no light sensor") : host.setupMessage;
        // Newer KS releases say there is no light level with source none.
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.light.onResult(true, lightLevel(true, null, "none"), null);
        host.settle();
        assert host.status.contains("no light sensor") : host.status;

        // While Adaptive brightness follows a Home Assistant sensor, KS lends it, and the plugin says where it comes from.
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.light.onResult(true, lightLevel(true, 40.0, "entity"), null);
        host.settle();
        assert host.status.contains("Night mode off (40 lx from Home Assistant)") : host.status;
        plugin.onEvent("settings.button", pressRead());
        assert "40 lx from Home Assistant".equals(host.setupMessage) : host.setupMessage;
        // KS sends a reading when Adaptive brightness goes back to the device's sensor.
        plugin.onEvent("ks.device.light", reading(2, "sensor"));
        host.settle();
        assert host.status.contains("Night mode on (2 lx)") : host.status;
        assert "set #B31D16".equals(host.lastTint()) : host.tints;
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.light.onResult(true, lightLevel(true, null), null);
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        assert host.status.contains("Waiting for the light sensor") : host.status;
        plugin.onEvent("settings.button", pressRead());
        assert "error".equals(host.setupState) && "No reading yet.".equals(host.setupMessage) : host.setupMessage;
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        settings.put("nightMode", "Room light sensor");
        plugin.configure(settings);
        host.light.onResult(false, null, "unavailable");
        host.settle();
        assert Boolean.FALSE.equals(host.options.get("nightActive"));
        // A reading after a failed read still works.
        plugin.onEvent("ks.device.light", reading(1));
        host.settle();
        assert Boolean.TRUE.equals(host.options.get("nightActive"));
        assert host.refused == 0 : "The plugin went over KS's budget " + host.refused + " times";

        // Always and Schedule tint the widgets too. Off gives them their own colors back.
        settings.put("nightMode", "Always"); settings.put("nightColor", "#00FF00"); settings.put("nightBrightness", 50);
        plugin.configure(settings);
        host.settle();
        assert "set #008000".equals(host.lastTint()) : host.tints;
        settings.put("nightMode", "Off");
        plugin.configure(settings);
        host.settle();
        assert "clear".equals(host.lastTint()) : host.tints;
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        settings.put("nightMode", "Schedule"); settings.put("nightStart", hour); settings.put("nightEnd", (hour + 1) % 24);
        plugin.configure(settings);
        host.settle();
        assert "set #008000".equals(host.lastTint()) || hour != java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) : host.tints;
        settings.put("nightColor", "#FF2A1F"); settings.put("nightBrightness", 70); settings.put("nightStart", 22); settings.put("nightEnd", 7);
        assert NightstandClockPlugin.scheduled(23, 22, 7) && NightstandClockPlugin.scheduled(6, 22, 7) && !NightstandClockPlugin.scheduled(7, 22, 7);
        assert NightstandClockPlugin.scheduled(13, 13, 15) && !NightstandClockPlugin.scheduled(15, 13, 15) && !NightstandClockPlugin.scheduled(5, 5, 5);

        // A late forecast after stop is ignored, and the plugin's thread is gone. Beside a widget there is no alarm.
        settings.put("nightMode", "Home Assistant entity");
        settings.put("layout", "Clock and widget");
        plugin.configure(settings);
        host.settle();
        assert host.options.get("alarm") == null && !host.subscriptions.contains("ha.entity.sensor.kiosk_next_alarm");
        plugin.onEvent("ks.ha.entity.weather.home", snapshot("rainy", new HashMap<>(attributes)));
        plugin.stop();
        int before = host.publications;
        if (host.pending != null) host.pending.onResult(true, forecastResponse(Arrays.asList(day(today, 5, 1))), null);
        Thread.sleep(1300);
        assert host.publications == before;
        for (Thread thread : Thread.getAllStackTraces().keySet()) assert !"nightstand-clock".equals(thread.getName()) : "Timer still running";

        // A Kiosk Satellite older than 2026.11.30 refuses the alarm event. The status says how to show an alarm anyway.
        Host old = new Host();
        old.noAlarms = true;
        NightstandClockPlugin older = new NightstandClockPlugin();
        settings.put("layout", "Full screen clock"); settings.put("alarmEntity", ""); settings.put("nightMode", "Off");
        older.start(old, settings);
        assert old.alarmReads == 0 && !old.subscriptions.contains("alarm.state") : old.subscriptions;
        assert old.status.contains("2026.11.30") : old.status;
        older.configure(new HashMap<String, Object>() {{ putAll(settings); put("layout", "Clock and widget"); }});
        older.stop();
        System.out.println("NightstandClockTest passed");
    }
}
