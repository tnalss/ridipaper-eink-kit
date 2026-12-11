package com.reoitapp.inkclock;

import android.content.Context;
import android.content.SharedPreferences;

public class CityPreset {
    public final String name;
    public final double lat;
    public final double lon;

    public CityPreset(String name, double lat, double lon) {
        this.name = name;
        this.lat = lat;
        this.lon = lon;
    }

    public static final CityPreset[] PRESETS = new CityPreset[] {
        new CityPreset("서울", 37.5665, 126.9780),
        new CityPreset("인천", 37.4563, 126.7052),
        new CityPreset("수원", 37.2636, 127.0286),
        new CityPreset("용인", 37.2411, 127.1776),
        new CityPreset("성남", 37.4201, 127.1262),
        new CityPreset("고양", 37.6584, 126.8320),
        new CityPreset("화성", 37.1995, 126.8312),
        new CityPreset("안양", 37.3943, 126.9568),
        new CityPreset("부천", 37.5034, 126.7660),
        new CityPreset("춘천", 37.8813, 127.7298),
        new CityPreset("강릉", 37.7519, 128.8761),
        new CityPreset("원주", 37.3422, 127.9202),
        new CityPreset("청주", 36.6424, 127.4890),
        new CityPreset("천안", 36.8151, 127.1139),
        new CityPreset("대전", 36.3504, 127.3845),
        new CityPreset("세종", 36.4801, 127.2890),
        new CityPreset("전주", 35.8242, 127.1480),
        new CityPreset("광주", 35.1595, 126.8526),
        new CityPreset("대구", 35.8714, 128.6014),
        new CityPreset("포항", 36.0190, 129.3435),
        new CityPreset("울산", 35.5384, 129.3114),
        new CityPreset("부산", 35.1796, 129.0756),
        new CityPreset("창원", 35.2279, 128.6811),
        new CityPreset("제주", 33.4996, 126.5312),
    };

    private static final String PREFS = "inkclock_prefs";
    private static final String KEY_CITY_NAME = "city_name";
    private static final String KEY_CITY_LAT = "city_lat";
    private static final String KEY_CITY_LON = "city_lon";
    private static final String KEY_KEEP_SCREEN = "keep_screen_on";
    private static final String KEY_USE_24H = "use_24h";
    private static final String KEY_REFRESH_MIN = "refresh_min";
    private static final String KEY_AUTO_WIFI = "auto_wifi_power_save";
    private static final String KEY_CACHED_JSON = "cached_weather_json";
    private static final String KEY_CACHED_TS = "cached_weather_ts";
    private static final String KEY_CACHED_CITY = "cached_weather_city";

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static CityPreset loadCity(Context ctx) {
        SharedPreferences p = sp(ctx);
        String name = p.getString(KEY_CITY_NAME, "서울");
        double lat = 37.5665;
        double lon = 126.9780;
        try {
            lat = Double.parseDouble(p.getString(KEY_CITY_LAT, "37.5665"));
            lon = Double.parseDouble(p.getString(KEY_CITY_LON, "126.9780"));
        } catch (Throwable ignored) {
        }
        return new CityPreset(name, lat, lon);
    }

    public static void saveCity(Context ctx, CityPreset city) {
        sp(ctx).edit()
            .putString(KEY_CITY_NAME, city.name)
            .putString(KEY_CITY_LAT, String.valueOf(city.lat))
            .putString(KEY_CITY_LON, String.valueOf(city.lon))
            .remove(KEY_CACHED_JSON)
            .remove(KEY_CACHED_TS)
            .remove(KEY_CACHED_CITY)
            .apply();
    }

    public static boolean isKeepScreenOn(Context ctx) {
        return sp(ctx).getBoolean(KEY_KEEP_SCREEN, true);
    }

    public static void setKeepScreenOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(KEY_KEEP_SCREEN, on).apply();
    }

    public static boolean isUse24h(Context ctx) {
        return sp(ctx).getBoolean(KEY_USE_24H, true);
    }

    public static void setUse24h(Context ctx, boolean use24h) {
        sp(ctx).edit().putBoolean(KEY_USE_24H, use24h).apply();
    }

    public static int getRefreshMin(Context ctx) {
        return sp(ctx).getInt(KEY_REFRESH_MIN, 60);
    }

    public static void setRefreshMin(Context ctx, int min) {
        sp(ctx).edit().putInt(KEY_REFRESH_MIN, min).apply();
    }

    public static boolean isAutoWifiPowerSave(Context ctx) {
        return sp(ctx).getBoolean(KEY_AUTO_WIFI, true);
    }

    public static void setAutoWifiPowerSave(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(KEY_AUTO_WIFI, on).apply();
    }

    public static void saveCachedWeather(Context ctx, String cityName, String json, long ts) {
        sp(ctx).edit()
            .putString(KEY_CACHED_CITY, cityName)
            .putString(KEY_CACHED_JSON, json)
            .putLong(KEY_CACHED_TS, ts)
            .apply();
    }

    public static String loadCachedWeatherJson(Context ctx, String cityName) {
        SharedPreferences p = sp(ctx);
        if (!cityName.equals(p.getString(KEY_CACHED_CITY, ""))) {
            return null;
        }
        return p.getString(KEY_CACHED_JSON, null);
    }

    public static long loadCachedWeatherTs(Context ctx, String cityName) {
        SharedPreferences p = sp(ctx);
        if (!cityName.equals(p.getString(KEY_CACHED_CITY, ""))) {
            return 0L;
        }
        return p.getLong(KEY_CACHED_TS, 0L);
    }
}
