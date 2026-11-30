// SPDX-License-Identifier: Apache-2.0
package nightstand.clock;

import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;

/**
 * Publishes the nightstand clock screensaver. The page draws the clock itself. This class turns the settings into
 * rendering options, follows the Home Assistant entities, the room's light and the kiosk's alarms behind the widgets
 * and night mode, and tints Kiosk Satellite's own widgets over the clock at night.
 *
 * KS callbacks and the plugin's own timer thread both change the state below, so every access holds {@code lock}.
 */
public final class NightstandClockPlugin implements KioskPlugin {
    static final String KEY = "standby";
    static final String TITLE = "Nightstand Clock";
    static final String ENTRY = "standby/index.html";
    static final long FORECAST_INTERVAL_MS = 30 * 60 * 1000L;
    static final long FORECAST_RETRY_MS = 5 * 60 * 1000L;
    /** KS allows four publish or remove calls a second. Stay under it with room for clock drift. */
    static final int PUBLICATIONS_PER_WINDOW = 3;
    static final long PUBLICATION_WINDOW_MS = 1100;
    static final long MAX_RETRY_MS = 60_000;
    static final String LIGHT_EVENT = "device.light";
    /** Night ends above the threshold times this, the margin KS's own Clock screensaver uses. */
    static final double LIGHT_MARGIN = 1.25;
    static final String ALARM_EVENT = "alarm.state";
    static final String SCREENSAVER_EVENT = "screensaver.state";
    /** How often the tint checks the clock, for the hours of a night mode Schedule. */
    static final long TINT_CHECK_MS = 30_000;

    private final Object lock = new Object();
    private PluginHost host;
    private boolean alive;
    private ScheduledExecutorService timer;
    private ScheduledFuture<?> pendingPublication;
    private final ArrayDeque<Long> publications = new ArrayDeque<>();
    private long retryDelay = PUBLICATION_WINDOW_MS;
    private Map<String, Object> settings = Collections.emptyMap();
    private final Set<String> subscribed = new LinkedHashSet<>();
    private String weatherEntity = "";
    private String nightEntity = "";
    private String alarmEntity = "";
    /** The next alarm as Home Assistant or KS wrote it, such as 2026-10-30T05:30:00+00:00, or null when none is set. */
    private String alarm;
    private boolean alarmKnown;
    /** Following KS's own alarms, when no Next alarm entity is picked. */
    private boolean alarmFollowed;
    private int alarmRevision;
    /** KS is older than its alarms for plugins, 2026.11.30. */
    private boolean alarmUnsupported;
    private Weather weather;
    private Weather.Day forecast;
    private long forecastAt;
    private int forecastRevision;
    private Map<String, Object> nightSnapshot;
    private boolean lightFollowed;
    private int lightRevision;
    /** Null until the host has answered whether the device has a sensor. */
    private Boolean lightPresent;
    /** Where the light level comes from: sensor, entity (Home Assistant) or none. Older KS releases leave it out. */
    private String lightSource;
    private Double roomLux;
    private Boolean nightActive;
    private Map<String, Object> published;
    private String lastStatus;
    /** The tint last asked of KS for its widgets over the clock, or null for their own colors. */
    private String tint;

    @Override public void start(PluginHost host, Map<String, Object> settings) {
        synchronized (lock) {
            this.host = host;
            alive = true;
            timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "nightstand-clock");
                thread.setDaemon(true);
                return thread;
            });
            // Weather entities can stay unchanged for hours, and the high and the low change at midnight.
            timer.scheduleWithFixedDelay(() -> {
                synchronized (lock) {
                    if (alive) refreshForecast();
                }
            }, FORECAST_INTERVAL_MS, FORECAST_INTERVAL_MS, TimeUnit.MILLISECONDS);
            // A Schedule starts and ends night mode on the hour, with no event to say so.
            timer.scheduleWithFixedDelay(() -> {
                synchronized (lock) {
                    if (alive) applyTint();
                }
            }, TINT_CHECK_MS, TINT_CHECK_MS, TimeUnit.MILLISECONDS);
            // KS drops the tint whenever the screensaver leaves the screen, so set it again each time it shows.
            host.subscribe(SCREENSAVER_EVENT);
            configure(settings);
        }
    }

    @Override public void configure(Map<String, Object> settings) {
        synchronized (lock) {
            this.settings = new HashMap<>(settings);
            boolean full = "Full screen clock".equals(ClockOptions.choice(settings.get("layout"), "Clock and widget", "Clock and widget", "Full screen clock"));
            // The Weather widget and the full screen digital clock show the weather.
            boolean weatherShown = full ? "Digital".equals(settings.get("fullscreenStyle")) : "Weather".equals(settings.get("widget"));
            String nextWeather = weatherShown ? ClockOptions.text(settings.get("weatherEntity")) : "";
            String nextNight = "Home Assistant entity".equals(settings.get("nightMode")) ? ClockOptions.text(settings.get("nightEntity")) : "";
            String nextAlarm = full ? ClockOptions.text(settings.get("alarmEntity")) : "";
            if (!nextWeather.equals(weatherEntity)) {
                weather = null;
                forecast = null;
                forecastAt = 0;
                forecastRevision++;
            }
            if (!nextNight.equals(nightEntity)) {
                nightSnapshot = null;
                nightActive = null;
            }
            if (!nextAlarm.equals(alarmEntity)) {
                alarm = null;
                alarmKnown = false;
            }
            weatherEntity = nextWeather;
            nightEntity = nextNight;
            alarmEntity = nextAlarm;
            follow();
            followLight("Room light sensor".equals(settings.get("nightMode")));
            // Without an entity, the full screen clocks show the kiosk's own alarms.
            followAlarm(full && alarmEntity.isEmpty());
            // The threshold may have changed while the entity or the sensor kept its value.
            updateNight();
            publish();
            applyTint();
        }
    }

    /** Subscribe to the entities in use and drop the others. Each subscription starts with a snapshot. */
    private void follow() {
        Set<String> wanted = new LinkedHashSet<>();
        if (!weatherEntity.isEmpty()) wanted.add(weatherEntity);
        if (!nightEntity.isEmpty()) wanted.add(nightEntity);
        if (!alarmEntity.isEmpty()) wanted.add(alarmEntity);
        for (String entity : new LinkedHashSet<>(subscribed)) {
            if (!wanted.contains(entity)) {
                host.unsubscribe("ha.entity." + entity);
                subscribed.remove(entity);
            }
        }
        for (String entity : wanted) {
            if (subscribed.add(entity)) host.subscribe("ha.entity." + entity);
        }
    }

    /** Start or stop following the device's light sensor. Unlike an entity, it sends no snapshot, so ask for the reading. */
    private void followLight(boolean wanted) {
        if (wanted == lightFollowed) return;
        lightFollowed = wanted;
        lightRevision++;
        lightPresent = null;
        lightSource = null;
        roomLux = null;
        nightActive = null;
        if (!wanted) {
            host.unsubscribe(LIGHT_EVENT);
            return;
        }
        host.subscribe(LIGHT_EVENT);
        final int revision = lightRevision;
        host.executeCommand("getLightLevel", Collections.emptyMap(), (ok, data, error) -> {
            synchronized (lock) {
                if (!alive || revision != lightRevision) return;
                if (!ok || !(data instanceof Map)) {
                    host.log("Could not read the light sensor: " + error);
                    return;
                }
                Map<?, ?> level = (Map<?, ?>) data;
                lightSource = level.get("source") instanceof String ? (String) level.get("source") : null;
                lightPresent = !Boolean.FALSE.equals(level.get("present")) && !"none".equals(lightSource);
                // A reading that arrived before this answer is the newer one.
                if (roomLux == null && level.get("lux") instanceof Number) roomLux = ((Number) level.get("lux")).doubleValue();
                updateNight();
                publish();
                applyTint();
            }
        });
    }

    /**
     * Start or stop following KS's own alarms. Like the light sensor, the event sends no snapshot, so ask for the state.
     * KS releases before 2026.11.30 refuse the subscription, and the status says so.
     */
    private void followAlarm(boolean wanted) {
        if (wanted == alarmFollowed) return;
        alarmFollowed = wanted;
        alarmRevision++;
        alarm = null;
        alarmKnown = false;
        if (!wanted) {
            if (!alarmUnsupported) host.unsubscribe(ALARM_EVENT);
            alarmUnsupported = false;
            return;
        }
        try {
            host.subscribe(ALARM_EVENT);
        } catch (IllegalArgumentException e) {
            alarmUnsupported = true;
            return;
        }
        final int revision = alarmRevision;
        host.executeCommand("getAlarmState", Collections.emptyMap(), (ok, data, error) -> {
            synchronized (lock) {
                // An event that arrived before this answer is the newer one.
                if (!alive || revision != alarmRevision || alarmKnown) return;
                if (!ok || !(data instanceof Map)) {
                    host.log("Could not read the kiosk's alarms: " + error);
                    return;
                }
                alarm = alarmTime(((Map<?, ?>) data).get("next"));
                alarmKnown = true;
                publish();
            }
        });
    }

    private double lightLevel() {
        return ClockOptions.number(settings.get("nightLux"), 5, 0, 10000);
    }

    /** " from Home Assistant" while KS's Adaptive brightness lends its Home Assistant sensor, else nothing. */
    private String lightOrigin() {
        return "entity".equals(lightSource) ? " from Home Assistant" : "";
    }

    /** The Read button under the level: the latest reading, shown under the button. */
    private void readLight(String run) {
        if (Boolean.FALSE.equals(lightPresent)) host.setupResult(run, "error", NO_LIGHT);
        else if (roomLux == null) host.setupResult(run, "error", "No reading yet.");
        else host.setupResult(run, "success", Math.round(roomLux) + " lx" + lightOrigin());
    }

    static final String NO_LIGHT = "This device has no light sensor, and Adaptive brightness in Kiosk Satellite follows no Home Assistant sensor.";

    @Override public void onEvent(String event, Map<String, Object> payload) {
        if (event.equals("settings.button")) {
            synchronized (lock) {
                if ("readLight".equals(payload.get("id")) && payload.get("run") instanceof String) readLight((String) payload.get("run"));
            }
            return;
        }
        if (event.equals("ks." + LIGHT_EVENT)) {
            synchronized (lock) {
                if (!lightFollowed || !(payload.get("lux") instanceof Number)) return;
                lightPresent = true;
                // KS sends a reading again when Adaptive brightness switches between the sensor and Home Assistant.
                if (payload.get("source") instanceof String) lightSource = (String) payload.get("source");
                roomLux = ((Number) payload.get("lux")).doubleValue();
                updateNight();
                publish();
                applyTint();
            }
            return;
        }
        if (event.equals("ks." + ALARM_EVENT)) {
            synchronized (lock) {
                if (!alarmFollowed) return;
                alarm = alarmTime(payload.get("next"));
                alarmKnown = true;
                publish();
            }
            return;
        }
        if (event.equals("ks." + SCREENSAVER_EVENT)) {
            synchronized (lock) {
                if (!alive) return;
                // Gone with the screensaver either way. On its return, ask for it again.
                tint = null;
                if (Boolean.TRUE.equals(payload.get("active"))) applyTint();
            }
            return;
        }
        if (!event.startsWith("ks.ha.entity.")) return;
        synchronized (lock) {
            String entity = event.substring("ks.ha.entity.".length());
            if (entity.equals(weatherEntity)) {
                weather = Weather.fromSnapshot(payload, today());
                refreshForecast();
            }
            if (entity.equals(nightEntity)) {
                nightSnapshot = payload;
                updateNight();
            }
            if (entity.equals(alarmEntity) && "available".equals(payload.get("status"))) {
                // While the entity is unavailable, such as during a Home Assistant restart, the alarm still rings.
                alarm = alarmTime(payload.get("state"));
                alarmKnown = true;
            }
            publish();
            applyTint();
        }
    }

    /** Whether the page shows night mode now, by the same rules as its own nightNow. */
    private boolean nightNow() {
        switch (ClockOptions.choice(settings.get("nightMode"), "Off", "Off", "Always", "Schedule", "Room light sensor", "Home Assistant entity")) {
            case "Always": return true;
            case "Schedule": return scheduled(Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                (int) ClockOptions.number(settings.get("nightStart"), 22, 0, 23), (int) ClockOptions.number(settings.get("nightEnd"), 7, 0, 23));
            case "Off": return false;
            default: return Boolean.TRUE.equals(nightActive);
        }
    }

    /** Night from the start hour up to the end hour, across midnight when the end comes first. Never when they match. */
    public static boolean scheduled(int hour, int start, int end) {
        if (start == end) return false;
        return start < end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    /** The night color dimmed by the night brightness over black, the way the page dims the clock. KS wants it opaque. */
    static String tintColor(String color, double brightness) {
        int rgb = Integer.parseInt(color.substring(1), 16);
        double scale = brightness / 100;
        return String.format(Locale.ROOT, "#%02X%02X%02X", Math.round((rgb >> 16 & 0xFF) * scale),
            Math.round((rgb >> 8 & 0xFF) * scale), Math.round((rgb & 0xFF) * scale));
    }

    /**
     * Draw Kiosk Satellite's widgets and At a Glance row over the clock in the night color, or give them their own
     * colors back. KS refuses while another screensaver shows, and releases before 2026.11.6 have no tint. Either way
     * nothing changes, so the answer does not matter.
     */
    private void applyTint() {
        String wanted = nightNow()
            ? tintColor(ClockOptions.color(settings.get("nightColor"), "#FF2A1F"), ClockOptions.number(settings.get("nightBrightness"), 70, 20, 100))
            : null;
        if (Objects.equals(wanted, tint)) return;
        tint = wanted;
        try {
            if (wanted != null) host.executeCommand("setScreensaverTint", Collections.singletonMap("color", wanted), (ok, data, error) -> {});
            else host.executeCommand("clearScreensaverTint", Collections.emptyMap(), (ok, data, error) -> {});
        } catch (RuntimeException e) {
            host.log("Kiosk Satellite cannot tint its widgets: " + e.getMessage());
        }
    }

    private void updateNight() {
        if (lightFollowed) {
            if (roomLux != null) nightActive = isDark(roomLux, lightLevel(), Boolean.TRUE.equals(nightActive));
            return;
        }
        // An unavailable entity, such as during a Home Assistant restart, keeps the last known answer.
        Boolean night = isNight(nightSnapshot, ClockOptions.number(settings.get("nightThreshold"), 10, 0, 1000), nightActive);
        if (night != null) nightActive = night;
    }

    /** Night at or below the threshold, day above the threshold times {@link #LIGHT_MARGIN}. In between, no change. */
    static boolean isDark(double lux, double threshold, boolean current) {
        if (lux <= threshold) return true;
        return lux <= threshold * LIGHT_MARGIN && current;
    }

    private static String today() {
        return Weather.localDate(System.currentTimeMillis());
    }

    /** Today's forecast, from the entity itself or from weather.get_forecasts. Null once its day has passed. */
    private Weather.Day shownForecast() {
        String today = today();
        if (weather != null && weather.today != null && today.equals(weather.today.date)) return weather.today;
        return forecast != null && today.equals(forecast.date) ? forecast : null;
    }

    /**
     * Recent weather entities keep the forecast behind weather.get_forecasts. Ask for it twice an hour, or every few
     * minutes while there is none for today, such as just after midnight or after a failure.
     */
    private void refreshForecast() {
        if (weather == null || weather.today != null) return;
        long now = System.currentTimeMillis();
        long wait = shownForecast() == null ? FORECAST_RETRY_MS : FORECAST_INTERVAL_MS;
        if (forecastAt != 0 && now - forecastAt < wait) return;
        forecastAt = now;
        final int revision = ++forecastRevision;
        final String entity = weatherEntity;
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "call_service");
        message.put("domain", "weather");
        message.put("service", "get_forecasts");
        message.put("service_data", Collections.singletonMap("type", "daily"));
        message.put("target", Collections.singletonMap("entity_id", entity));
        message.put("return_response", true);
        try {
            host.haCall(message, (ok, data, error) -> {
                synchronized (lock) {
                    if (!alive || revision != forecastRevision) return;
                    if (!ok) {
                        host.log("No daily forecast for " + entity + ": " + error);
                        return;
                    }
                    forecast = Weather.fromForecastResponse(data, entity, today());
                    publish();
                }
            });
        } catch (UnsupportedOperationException e) {
            host.log("This Kiosk Satellite cannot call Home Assistant services, so the forecast stays hidden.");
        }
    }

    /** The timestamp state of a next alarm sensor, or null for unknown and anything else that is not a date and time. */
    static String alarmTime(Object state) {
        return state instanceof String && ((String) state).trim().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}.*") ? ((String) state).trim() : null;
    }

    /** The margin a numeric entity must climb above the threshold to end the night, so a flickering sensor holds still. */
    static double hysteresis(double threshold) {
        return Math.max(1, threshold * 0.1);
    }

    /**
     * Night for on, true and below_horizon. A number means night below the threshold, and while it is already night,
     * until it climbs past the threshold plus {@link #hysteresis}. Null when HA has no state.
     */
    static Boolean isNight(Map<String, Object> snapshot, double threshold, Boolean current) {
        if (snapshot == null || !"available".equals(snapshot.get("status")) || !(snapshot.get("state") instanceof String)) return null;
        String state = ((String) snapshot.get("state")).trim().toLowerCase(Locale.ROOT);
        Double value = Weather.number(state);
        if (value != null) return value < threshold + (Boolean.TRUE.equals(current) ? hysteresis(threshold) : 0);
        return state.equals("on") || state.equals("true") || state.equals("below_horizon") || state.equals("night");
    }

    /**
     * Publish the current options if they changed, within KS's budget. Over the budget, or when KS refuses, publish the
     * latest state later instead. A refused publication would otherwise end the session.
     */
    private void publish() {
        if (!alive) return;
        Weather.Day today = shownForecast();
        Map<String, Object> options = ClockOptions.options(settings, weather, today, nightActive, alarm);
        showStatus(today);
        if (options.equals(published)) {
            cancelPendingPublication();
            return;
        }
        long now = System.currentTimeMillis();
        while (!publications.isEmpty() && now - publications.peekFirst() >= PUBLICATION_WINDOW_MS) publications.pollFirst();
        if (publications.size() >= PUBLICATIONS_PER_WINDOW) {
            publishLater(publications.peekFirst() + PUBLICATION_WINDOW_MS - now);
            return;
        }
        try {
            host.publishScreensaverAsset(KEY, TITLE, ENTRY, options);
        } catch (RuntimeException e) {
            if (!alive) return;
            host.log("Kiosk Satellite refused the screensaver update, trying again: " + e.getMessage());
            publications.addLast(now);
            publishLater(retryDelay);
            retryDelay = Math.min(MAX_RETRY_MS, retryDelay * 2);
            return;
        }
        publications.addLast(now);
        retryDelay = PUBLICATION_WINDOW_MS;
        published = options;
        cancelPendingPublication();
    }

    /** One deferred publication at a time. It reads the state when it runs, so it always sends the latest. */
    private void publishLater(long delay) {
        if (pendingPublication != null && !pendingPublication.isDone()) return;
        pendingPublication = timer.schedule(() -> {
            synchronized (lock) {
                pendingPublication = null;
                publish();
            }
        }, Math.max(1, delay), TimeUnit.MILLISECONDS);
    }

    private void cancelPendingPublication() {
        if (pendingPublication != null) {
            pendingPublication.cancel(false);
            pendingPublication = null;
        }
    }

    private void showStatus(Weather.Day today) {
        StringBuilder status = new StringBuilder("Choose Nightstand Clock under Screensaver > Screensaver mode.");
        if (!weatherEntity.isEmpty()) {
            status.append(weather == null || weather.temperature == null
                ? " Waiting for " + weatherEntity + "."
                : " Weather: " + weather.condition + ", " + Math.round(weather.temperature) + "°"
                    + (today != null ? " (" + Math.round(today.high) + "° / " + Math.round(today.low) + "°)" : "") + ".");
        }
        if (!nightEntity.isEmpty()) {
            status.append(nightActive == null ? " Waiting for " + nightEntity + "." : nightActive ? " Night mode on." : " Night mode off.");
        }
        if (lightFollowed) {
            if (Boolean.FALSE.equals(lightPresent)) status.append(" ").append(NO_LIGHT).append(" Night mode stays off.");
            else if (roomLux == null) status.append(" Waiting for the light sensor.");
            else status.append(Boolean.TRUE.equals(nightActive) ? " Night mode on (" : " Night mode off (")
                .append(Math.round(roomLux)).append(" lx").append(lightOrigin()).append(").");
        }
        if (!alarmEntity.isEmpty()) {
            status.append(!alarmKnown ? " Waiting for " + alarmEntity + "." : alarm == null ? " No alarm set." : " Next alarm: " + alarm + ".");
        } else if (alarmFollowed) {
            status.append(alarmUnsupported ? " Kiosk Satellite 2026.11.30 or newer shows its alarms here. Until then, pick a Next alarm entity."
                : !alarmKnown ? " Waiting for the kiosk's alarms." : alarm == null ? " No alarm set." : " Next alarm: " + alarm + ".");
        }
        String text = status.toString();
        if (text.equals(lastStatus)) return;
        lastStatus = text;
        host.status(text, false);
    }

    @Override public void execute(String command, Map<String, Object> arguments) {
        throw new IllegalArgumentException("Nightstand Clock has no actions");
    }

    @Override public void stop() throws InterruptedException {
        ScheduledExecutorService ending;
        synchronized (lock) {
            alive = false;
            // KS removes the screensaver and every subscription when the session ends.
            subscribed.clear();
            lightFollowed = false;
            alarmFollowed = false;
            tint = null;
            published = null;
            ending = timer;
            timer = null;
        }
        // Plugin threads must end before stop returns. Wait outside the lock so a running task can finish.
        if (ending != null) {
            ending.shutdownNow();
            ending.awaitTermination(1, TimeUnit.SECONDS);
        }
    }
}
