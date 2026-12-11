package com.reoitapp.inkclock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

public class WeatherService {
    private static final TimeZone KST = TimeZone.getTimeZone("Asia/Seoul");

    public static class ForecastSlot {
        public String label;
        public String hourLabel;
        public double temp = Double.NaN;
        public int code = -1;
        public String icon = "unknown";
        public String state = "확인 중";
    }

    public static class WeatherData {
        public long fetchedAtMs;
        public double currentTemp = Double.NaN;
        public int currentCode = -1;
        public String currentIcon = "unknown";
        public String currentState = "확인 중";
        public double minTemp = Double.NaN;
        public double maxTemp = Double.NaN;
        public boolean hasPrecipitation = false;
        public String precipSummary = "오늘 비·눈 예보 확인 중";
        public ForecastSlot[] slots = new ForecastSlot[4];
        public double yesterdayTemp = Double.NaN;
        public int yesterdayCode = -1;
        public String yesterdayState = "확인 중";
        public double todayCompareTemp = Double.NaN;
        public String todayCompareState = "확인 중";
        public String diffText = "";
    }

    public static class CityCandidate {
        public final String displayName;
        public final String detail;
        public final double lat;
        public final double lon;

        public CityCandidate(String displayName, String detail, double lat, double lon) {
            this.displayName = displayName;
            this.detail = detail;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "InkClock/1.0 (Android)");
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new RuntimeException("HTTP " + code);
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();
            return sb.toString();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static String fetchForecastJson(double lat, double lon) throws Exception {
        String url = String.format(
            Locale.US,
            "http://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,weather_code,rain,showers,snowfall"
                + "&hourly=temperature_2m,weather_code,rain,showers,snowfall"
                + "&daily=temperature_2m_max,temperature_2m_min"
                + "&timezone=Asia%%2FSeoul&past_days=1&forecast_days=2",
            lat, lon
        );
        return httpGet(url);
    }

    public static List<CityCandidate> searchCities(String query) throws Exception {
        String enc = URLEncoder.encode(query.trim(), "UTF-8");
        String url = "http://geocoding-api.open-meteo.com/v1/search?name=" + enc + "&count=10&language=ko";
        String body = httpGet(url);
        JSONObject root = new JSONObject(body);
        JSONArray results = root.optJSONArray("results");
        List<CityCandidate> out = new ArrayList<CityCandidate>();
        if (results == null) {
            return out;
        }
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "").trim();
            if (name.length() == 0) continue;
            double lat = item.optDouble("latitude", Double.NaN);
            double lon = item.optDouble("longitude", Double.NaN);
            if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
            String admin1 = item.optString("admin1", "").trim();
            String country = item.optString("country", "").trim();
            String cc = item.optString("country_code", "").trim();
            StringBuilder detail = new StringBuilder();
            if (admin1.length() > 0 && !admin1.equals(name)) {
                detail.append(admin1);
            }
            if (country.length() > 0) {
                if (detail.length() > 0) detail.append(", ");
                detail.append(country);
            } else if (cc.length() > 0) {
                if (detail.length() > 0) detail.append(", ");
                detail.append(cc);
            }
            out.add(new CityCandidate(name, detail.toString(), lat, lon));
        }
        return out;
    }

    public static WeatherData parseWeather(String jsonStr, long fetchedAtMs) throws Exception {
        JSONObject root = new JSONObject(jsonStr);
        WeatherData wd = new WeatherData();
        wd.fetchedAtMs = fetchedAtMs;

        JSONObject cur = root.optJSONObject("current");
        if (cur != null) {
            wd.currentTemp = cur.optDouble("temperature_2m", Double.NaN);
            wd.currentCode = cur.optInt("weather_code", -1);
            wd.currentIcon = iconForCode(wd.currentCode);
            wd.currentState = labelForCode(wd.currentCode);
        }

        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        dayFmt.setTimeZone(KST);
        SimpleDateFormat hourFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US);
        hourFmt.setTimeZone(KST);

        Calendar nowCal = Calendar.getInstance(KST);
        String todayDate = dayFmt.format(nowCal.getTime());
        String nowHourKey = hourFmt.format(nowCal.getTime());

        Calendar yestCal = (Calendar) nowCal.clone();
        yestCal.add(Calendar.DAY_OF_MONTH, -1);
        String yestHourKey = hourFmt.format(yestCal.getTime());

        JSONObject daily = root.optJSONObject("daily");
        if (daily != null) {
            JSONArray dTimes = daily.optJSONArray("time");
            JSONArray dMins = daily.optJSONArray("temperature_2m_min");
            JSONArray dMaxs = daily.optJSONArray("temperature_2m_max");
            if (dTimes != null) {
                for (int i = 0; i < dTimes.length(); i++) {
                    if (todayDate.equals(dTimes.optString(i))) {
                        if (dMins != null) wd.minTemp = dMins.optDouble(i, Double.NaN);
                        if (dMaxs != null) wd.maxTemp = dMaxs.optDouble(i, Double.NaN);
                        break;
                    }
                }
            }
        }

        JSONObject hourly = root.optJSONObject("hourly");
        Map<String, Integer> hourIdx = new HashMap<String, Integer>();
        JSONArray hTimes = hourly != null ? hourly.optJSONArray("time") : null;
        JSONArray hTemps = hourly != null ? hourly.optJSONArray("temperature_2m") : null;
        JSONArray hCodes = hourly != null ? hourly.optJSONArray("weather_code") : null;
        JSONArray hRain = hourly != null ? hourly.optJSONArray("rain") : null;
        JSONArray hShowers = hourly != null ? hourly.optJSONArray("showers") : null;
        JSONArray hSnow = hourly != null ? hourly.optJSONArray("snowfall") : null;

        if (hTimes != null) {
            for (int i = 0; i < hTimes.length(); i++) {
                hourIdx.put(hTimes.optString(i), i);
            }
        }

        // 캐시된 지 45분 이상 지났으면 48시간 시간별 예보에서 현재 시각 데이터로 슬라이딩
        long ageMs = Math.max(0L, System.currentTimeMillis() - fetchedAtMs);
        if (ageMs >= 45L * 60L * 1000L) {
            Integer curHourIdx = hourIdx.get(nowHourKey);
            if (curHourIdx != null) {
                if (hTemps != null) wd.currentTemp = hTemps.optDouble(curHourIdx, wd.currentTemp);
                if (hCodes != null) {
                    int hc = hCodes.optInt(curHourIdx, -1);
                    if (hc >= 0) {
                        wd.currentCode = hc;
                        wd.currentIcon = iconForCode(hc);
                        wd.currentState = labelForCode(hc);
                    }
                }
            }
        }

        int[] offsets = new int[] { 0, 3, 6, 9 };
        String[] offsetLabels = new String[] { "지금", "+3시간", "+6시간", "+9시간" };
        for (int s = 0; s < 4; s++) {
            ForecastSlot slot = new ForecastSlot();
            slot.label = offsetLabels[s];
            Calendar sc = (Calendar) nowCal.clone();
            sc.add(Calendar.HOUR_OF_DAY, offsets[s]);
            String key = hourFmt.format(sc.getTime());
            slot.hourLabel = String.format(Locale.KOREA, "%02d시", sc.get(Calendar.HOUR_OF_DAY));
            Integer idx = hourIdx.get(key);
            if (s == 0 && !Double.isNaN(wd.currentTemp)) {
                slot.temp = wd.currentTemp;
                slot.code = wd.currentCode;
                slot.icon = wd.currentIcon;
                slot.state = wd.currentState;
            } else if (idx != null) {
                if (hTemps != null) slot.temp = hTemps.optDouble(idx, Double.NaN);
                if (hCodes != null) slot.code = hCodes.optInt(idx, -1);
                slot.icon = iconForCode(slot.code);
                slot.state = labelForCode(slot.code);
            } else {
                slot.state = "자료 없음";
            }
            wd.slots[s] = slot;
        }

        // 강수/강설 요약 (현재 시각 이후 ~ 오늘 밤/내일 새벽 +9시간 내)
        if (hTimes != null) {
            boolean anyRain = false;
            boolean anySnow = false;
            double maxPrecipMm = 0.0;
            int firstWetHour = -1;
            int lastWetHour = -1;
            for (int h = 0; h <= 12; h++) {
                Calendar hc = (Calendar) nowCal.clone();
                hc.add(Calendar.HOUR_OF_DAY, h);
                String key = hourFmt.format(hc.getTime());
                Integer idx = hourIdx.get(key);
                if (idx == null) continue;
                double r = hRain != null ? Math.max(0.0, hRain.optDouble(idx, 0.0)) : 0.0;
                double sh = hShowers != null ? Math.max(0.0, hShowers.optDouble(idx, 0.0)) : 0.0;
                double sn = hSnow != null ? Math.max(0.0, hSnow.optDouble(idx, 0.0)) : 0.0;
                int c = hCodes != null ? hCodes.optInt(idx, -1) : -1;
                boolean snowCode = (c == 71 || c == 73 || c == 75 || c == 77 || c == 85 || c == 86 || c == 56 || c == 57 || c == 66 || c == 67);
                boolean rainCode = (c == 51 || c == 53 || c == 55 || c == 61 || c == 63 || c == 65 || c == 80 || c == 81 || c == 82 || c == 95 || c == 96 || c == 99);
                if (sn > 0.05 || snowCode) anySnow = true;
                if (r + sh > 0.05 || rainCode) anyRain = true;
                if (r + sh + sn > 0.05 || snowCode || rainCode) {
                    int hr = hc.get(Calendar.HOUR_OF_DAY);
                    if (firstWetHour < 0) firstWetHour = hr;
                    lastWetHour = hr;
                    maxPrecipMm = Math.max(maxPrecipMm, r + sh + sn);
                }
            }
            if (anyRain || anySnow) {
                wd.hasPrecipitation = true;
                String kind = (anyRain && anySnow) ? "비·눈" : (anySnow ? "눈" : "비");
                if (firstWetHour >= 0) {
                    if (firstWetHour == lastWetHour) {
                        wd.precipSummary = String.format(Locale.KOREA, "%d시 무렵 %s 예보 (약 %.1fmm)", firstWetHour, kind, maxPrecipMm);
                    } else {
                        wd.precipSummary = String.format(Locale.KOREA, "%d~%d시 %s 예보 (최대 %.1fmm)", firstWetHour, lastWetHour, kind, maxPrecipMm);
                    }
                } else {
                    wd.precipSummary = kind + " 예보 있음";
                }
            } else {
                wd.hasPrecipitation = false;
                wd.precipSummary = "향후 12시간 비·눈 소식 없음";
            }
        }

        // 어제 같은 시간대 비교
        Integer yIdx = hourIdx.get(yestHourKey);
        if (yIdx != null) {
            if (hTemps != null) wd.yesterdayTemp = hTemps.optDouble(yIdx, Double.NaN);
            if (hCodes != null) wd.yesterdayCode = hCodes.optInt(yIdx, -1);
            wd.yesterdayState = labelForCode(wd.yesterdayCode);
        } else {
            wd.yesterdayState = "자료 없음";
        }

        if (!Double.isNaN(wd.currentTemp)) {
            wd.todayCompareTemp = wd.currentTemp;
            wd.todayCompareState = wd.currentState;
        } else {
            Integer tIdx = hourIdx.get(nowHourKey);
            if (tIdx != null) {
                if (hTemps != null) wd.todayCompareTemp = hTemps.optDouble(tIdx, Double.NaN);
                if (hCodes != null) wd.todayCompareState = labelForCode(hCodes.optInt(tIdx, -1));
            }
        }

        if (!Double.isNaN(wd.todayCompareTemp) && !Double.isNaN(wd.yesterdayTemp)) {
            int diff = (int) (Math.round(wd.todayCompareTemp) - Math.round(wd.yesterdayTemp));
            if (diff > 0) {
                wd.diffText = "어제보다 " + diff + "° 높음";
            } else if (diff < 0) {
                wd.diffText = "어제보다 " + (-diff) + "° 낮음";
            } else {
                wd.diffText = "어제와 기온 동일";
            }
        } else {
            wd.diffText = "";
        }

        return wd;
    }

    public static String iconForCode(int code) {
        if (code == 0) return "sun";
        if (code == 1 || code == 2) return "partly";
        if (code == 3) return "cloud";
        if (code == 45 || code == 48) return "fog";
        if (code == 51 || code == 53 || code == 55 || code == 61 || code == 63 || code == 65 || code == 80 || code == 81 || code == 82) return "rain";
        if (code == 71 || code == 73 || code == 75 || code == 77 || code == 85 || code == 86) return "snow";
        if (code == 56 || code == 57 || code == 66 || code == 67) return "mixed";
        if (code == 95 || code == 96 || code == 99) return "thunder";
        return "unknown";
    }

    public static String labelForCode(int code) {
        switch (code) {
            case 0: return "맑음";
            case 1: return "대체로 맑음";
            case 2: return "구름 조금";
            case 3: return "흐림";
            case 45:
            case 48: return "안개";
            case 51:
            case 53:
            case 55: return "이슬비";
            case 56:
            case 57:
            case 66:
            case 67: return "진눈깨비";
            case 61: return "약한 비";
            case 63: return "비";
            case 65: return "강한 비";
            case 71: return "약한 눈";
            case 73: return "눈";
            case 75: return "많은 눈";
            case 77: return "싸락눈";
            case 80:
            case 81:
            case 82: return "소나기";
            case 85:
            case 86: return "눈보라";
            case 95:
            case 96:
            case 99: return "천둥번개";
            default: return "날씨 미상";
        }
    }
}
