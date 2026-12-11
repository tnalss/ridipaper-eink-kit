package com.reoitapp.inkclock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class MainActivity extends Activity implements ClockDashboardView.OnActionListener {
    private static final String TAG = "InkClock";
    private static final TimeZone KST = TimeZone.getTimeZone("Asia/Seoul");
    private static final long STALE_MS = 60L * 60L * 1000L;
    private static final long ANTI_GHOST_MS = 15L * 60L * 1000L;
    private static final long WIFI_CONNECT_TIMEOUT_MS = 45000L;

    private ClockDashboardView dashboardView;
    private CityPreset currentCity;
    private WeatherService.WeatherData currentWeather;
    private volatile boolean fetching = false;
    private long lastFlashMs = 0L;
    private long lastAttemptMs = 0L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean waitingWifiForFetch = false;
    private boolean pendingFlashAfterFetch = false;
    private boolean autoWifiTurnedOff = false;
    private int lastParsedHour = -1;
    private long lastBackPressMs = 0L;
    private Toast backToast = null;
    private boolean isForeground = false;

    private final Runnable wifiTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (!waitingWifiForFetch) return;
            waitingWifiForFetch = false;
            Log.w(TAG, "autoWifi connect timeout -> disable wifi");
            setWifiEnabledSafe(false);
            autoWifiTurnedOff = true;
            updateWeatherStatus(true);
        }
    };

    private final Runnable wifiOffTask = new Runnable() {
        @Override
        public void run() {
            if (waitingWifiForFetch || fetching) return;
            setWifiEnabledSafe(false);
            autoWifiTurnedOff = true;
            updateWeatherStatus(currentWeather == null);
        }
    };

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(act)) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean chg = (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL);
                int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
                dashboardView.setBattery(pct, chg);
            } else if (Intent.ACTION_TIME_TICK.equals(act)
                    || Intent.ACTION_TIME_CHANGED.equals(act)
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(act)) {
                onMinuteTick();
            } else if (ConnectivityManager.CONNECTIVITY_ACTION.equals(act)) {
                if (isNetworkConnected()) {
                    if (waitingWifiForFetch) {
                        waitingWifiForFetch = false;
                        mainHandler.removeCallbacks(wifiTimeoutTask);
                        final boolean flash = pendingFlashAfterFetch;
                        pendingFlashAfterFetch = false;
                        Log.i(TAG, "network connected -> auto refresh");
                        mainHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                fetchWeatherAsync(flash);
                            }
                        }, 500L);
                    } else if (!fetching) {
                        long now = System.currentTimeMillis();
                        int refreshMin = CityPreset.getRefreshMin(MainActivity.this);
                        boolean noWeather = (currentWeather == null);
                        boolean oldWeather = (refreshMin > 0 && currentWeather != null && (now - currentWeather.fetchedAtMs >= 5L * 60L * 1000L));
                        if ((noWeather || oldWeather) && (now - lastAttemptMs >= 60L * 1000L)) {
                            Log.i(TAG, "network connected -> auto refresh");
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    fetchWeatherAsync(false);
                                }
                            }, 500L);
                        }
                    }
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dashboardView = new ClockDashboardView(this);
        dashboardView.setOnActionListener(this);
        setContentView(dashboardView);

        currentCity = CityPreset.loadCity(this);
        dashboardView.setCityName(currentCity.name);
        dashboardView.setUse24h(CityPreset.isUse24h(this));
        lastFlashMs = System.currentTimeMillis();
        lastParsedHour = Calendar.getInstance(KST).get(Calendar.HOUR_OF_DAY);

        applyScreenFlags();
        loadCachedWeather();

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        registerReceiver(systemReceiver, filter);

        requestWeatherRefresh(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        applyScreenFlags();
        onMinuteTick();
    }

    @Override
    protected void onPause() {
        isForeground = false;
        super.onPause();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        Log.i(TAG, "onUserLeaveHint -> exitAppCompletely");
        exitAppCompletely();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        if (waitingWifiForFetch) {
            waitingWifiForFetch = false;
            setWifiEnabledSafe(false);
        }
        try {
            unregisterReceiver(systemReceiver);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showSettingsMenu();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        long now = System.currentTimeMillis();
        if (now - lastBackPressMs <= 2000L) {
            if (backToast != null) {
                backToast.cancel();
            }
            exitAppCompletely();
            return;
        }
        lastBackPressMs = now;
        if (backToast != null) {
            backToast.cancel();
        }
        backToast = Toast.makeText(this, "한 번 더 누르면 종료합니다", Toast.LENGTH_SHORT);
        backToast.show();
    }

    private void exitAppCompletely() {
        mainHandler.removeCallbacksAndMessages(null);
        if (waitingWifiForFetch) {
            waitingWifiForFetch = false;
            setWifiEnabledSafe(false);
        }
        try {
            unregisterReceiver(systemReceiver);
        } catch (Throwable ignored) {
        }
        finish();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, 150L);
    }

    private void applyScreenFlags() {
        Window w = getWindow();
        if (w == null) return;
        if (CityPreset.isKeepScreenOn(this)) {
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        WindowManager.LayoutParams lp = w.getAttributes();
        if (lp != null && lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            w.setAttributes(lp);
        }
    }

    private boolean isNetworkConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = (cm != null) ? cm.getActiveNetworkInfo() : null;
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    private void setWifiEnabledSafe(boolean enable) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                boolean ok = wm.setWifiEnabled(enable);
                Log.i(TAG, "autoWifi -> " + (enable ? "enable" : "disable") + " wifi (ok=" + ok + ")");
            }
        } catch (Throwable t) {
            Log.e(TAG, "setWifiEnabledSafe failed", t);
        }
    }

    private void loadCachedWeather() {
        String cachedJson = CityPreset.loadCachedWeatherJson(this, currentCity.name);
        long cachedTs = CityPreset.loadCachedWeatherTs(this, currentCity.name);
        if (cachedJson != null && cachedTs > 0L) {
            try {
                currentWeather = WeatherService.parseWeather(cachedJson, cachedTs);
                lastParsedHour = Calendar.getInstance(KST).get(Calendar.HOUR_OF_DAY);
                updateWeatherStatus(false);
                return;
            } catch (Throwable ignored) {
            }
        }
        currentWeather = null;
        dashboardView.setWeather(null, "날씨 불러오는 중");
    }

    private void updateWeatherStatus(boolean failedNow) {
        if (currentWeather == null) {
            dashboardView.setWeather(null, failedNow ? "오프라인 · 시계 모드" : "날씨 불러오는 중");
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.KOREA);
        fmt.setTimeZone(KST);
        String ts = fmt.format(new Date(currentWeather.fetchedAtMs));
        int refreshMin = CityPreset.getRefreshMin(this);
        long staleThreshold = Math.max(STALE_MS, (refreshMin > 0 ? refreshMin * 60L * 1000L : STALE_MS) + 30L * 60L * 1000L);
        long age = System.currentTimeMillis() - currentWeather.fetchedAtMs;
        String suffix = (age >= staleThreshold) ? " (오래된 자료)" : ((autoWifiTurnedOff && CityPreset.isAutoWifiPowerSave(this)) ? " · Wi-Fi 절전" : "");
        String prefix = failedNow ? "오프라인 유지 · " : "날씨 ";
        dashboardView.setWeather(currentWeather, prefix + ts + " 갱신" + suffix);
    }

    private void onMinuteTick() {
        long now = System.currentTimeMillis();
        if (now - lastFlashMs >= ANTI_GHOST_MS) {
            lastFlashMs = now;
            dashboardView.triggerAntiGhostFlash();
        } else {
            dashboardView.invalidate();
        }

        int curHour = Calendar.getInstance(KST).get(Calendar.HOUR_OF_DAY);
        if (curHour != lastParsedHour) {
            lastParsedHour = curHour;
            if (currentWeather != null) {
                String cachedJson = CityPreset.loadCachedWeatherJson(this, currentCity.name);
                if (cachedJson != null) {
                    try {
                        currentWeather = WeatherService.parseWeather(cachedJson, currentWeather.fetchedAtMs);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        if (currentWeather != null) {
            updateWeatherStatus(false);
        }

        int refreshMin = CityPreset.getRefreshMin(this);
        if (refreshMin > 0 && isForeground) {
            long intervalMs = refreshMin * 60L * 1000L;
            long lastGood = (currentWeather != null) ? currentWeather.fetchedAtMs : 0L;
            boolean due = (lastGood == 0L || now - lastGood >= intervalMs);
            if (due && (now - lastAttemptMs >= 60L * 1000L)) {
                requestWeatherRefresh(false);
            }
        }
    }

    private void requestWeatherRefresh(boolean withFlash) {
        if (fetching || waitingWifiForFetch) return;
        mainHandler.removeCallbacks(wifiOffTask);
        if (isNetworkConnected()) {
            fetchWeatherAsync(withFlash);
            return;
        }
        if (CityPreset.isAutoWifiPowerSave(this)) {
            waitingWifiForFetch = true;
            pendingFlashAfterFetch = withFlash;
            autoWifiTurnedOff = false;
            lastAttemptMs = System.currentTimeMillis();
            if (currentWeather == null) {
                dashboardView.setStatusText("Wi-Fi 연결 중...");
            }
            setWifiEnabledSafe(true);
            mainHandler.removeCallbacks(wifiTimeoutTask);
            mainHandler.postDelayed(wifiTimeoutTask, WIFI_CONNECT_TIMEOUT_MS);
        } else {
            updateWeatherStatus(true);
        }
    }

    private void scheduleWifiOffIfNeeded() {
        if (!CityPreset.isAutoWifiPowerSave(this)) return;
        mainHandler.removeCallbacks(wifiOffTask);
        mainHandler.postDelayed(wifiOffTask, 2000L);
    }

    private void fetchWeatherAsync(final boolean withFlash) {
        if (fetching) return;
        fetching = true;
        lastAttemptMs = System.currentTimeMillis();
        final CityPreset targetCity = currentCity;
        if (currentWeather == null) {
            dashboardView.setStatusText("날씨 불러오는 중 (" + targetCity.name + ")");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String json = WeatherService.fetchForecastJson(targetCity.lat, targetCity.lon);
                    long now = System.currentTimeMillis();
                    final WeatherService.WeatherData parsed = WeatherService.parseWeather(json, now);
                    CityPreset.saveCachedWeather(MainActivity.this, targetCity.name, json, now);
                    Log.i(TAG, "weather ok: " + targetCity.name + " temp=" + parsed.currentTemp + " state=" + parsed.currentState);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            fetching = false;
                            if (!targetCity.name.equals(currentCity.name)) return;
                            currentWeather = parsed;
                            lastParsedHour = Calendar.getInstance(KST).get(Calendar.HOUR_OF_DAY);
                            autoWifiTurnedOff = false;
                            updateWeatherStatus(false);
                            if (withFlash) {
                                lastFlashMs = System.currentTimeMillis();
                                dashboardView.triggerAntiGhostFlash();
                            }
                            scheduleWifiOffIfNeeded();
                        }
                    });
                } catch (final Throwable t) {
                    Log.e(TAG, "weather fetch failed", t);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            fetching = false;
                            updateWeatherStatus(true);
                            if (withFlash) {
                                lastFlashMs = System.currentTimeMillis();
                                dashboardView.triggerAntiGhostFlash();
                            }
                            scheduleWifiOffIfNeeded();
                        }
                    });
                }
            }
        }).start();
    }

    @Override
    public void onCityAreaTapped() {
        showCitySelectorDialog();
    }

    @Override
    public void onDashboardTapped() {
        showSettingsMenu();
    }

    @Override
    public void onDashboardLongPressed() {
        Toast.makeText(this, "새로고침 및 잔상 제거", Toast.LENGTH_SHORT).show();
        lastAttemptMs = 0L;
        requestWeatherRefresh(true);
    }

    private void selectCity(CityPreset newCity) {
        currentCity = newCity;
        CityPreset.saveCity(this, newCity);
        currentWeather = null;
        autoWifiTurnedOff = false;
        dashboardView.setCityName(newCity.name);
        dashboardView.setWeather(null, "날씨 불러오는 중 (" + newCity.name + ")");
        lastAttemptMs = 0L;
        requestWeatherRefresh(true);
    }

    private void showCitySelectorDialog() {
        if (isFinishing()) return;
        final String[] labels = new String[CityPreset.PRESETS.length + 2];
        labels[0] = "[검색] 도시 · 동네 이름 찾기";
        labels[1] = "[직접 입력] 위도 · 경도 설정";
        for (int i = 0; i < CityPreset.PRESETS.length; i++) {
            CityPreset cp = CityPreset.PRESETS[i];
            boolean selected = cp.name.equals(currentCity.name);
            labels[i + 2] = (selected ? "✓ " : "   ") + cp.name;
        }

        new AlertDialog.Builder(this)
            .setTitle("지역 선택 (현재: " + currentCity.name + ")")
            .setItems(labels, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which == 0) {
                        showCitySearchDialog();
                    } else if (which == 1) {
                        showManualCoordDialog();
                    } else {
                        selectCity(CityPreset.PRESETS[which - 2]);
                    }
                }
            })
            .setNegativeButton("닫기", null)
            .show();
    }

    private void showCitySearchDialog() {
        if (isFinishing()) return;
        final EditText et = new EditText(this);
        et.setHint("예: 분당, 강남, 해운대, 제주, Tokyo");
        et.setSingleLine(true);

        new AlertDialog.Builder(this)
            .setTitle("도시 · 동네 이름 검색")
            .setView(et)
            .setPositiveButton("검색", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    final String q = et.getText().toString().trim();
                    if (q.length() == 0) return;
                    final boolean needAutoWifi = !isNetworkConnected() && CityPreset.isAutoWifiPowerSave(MainActivity.this);
                    Toast.makeText(MainActivity.this, needAutoWifi ? ("Wi-Fi 연결 후 '" + q + "' 검색 중...") : ("'" + q + "' 검색 중..."), Toast.LENGTH_SHORT).show();
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (needAutoWifi) {
                                    setWifiEnabledSafe(true);
                                    for (int i = 0; i < 24 && !isNetworkConnected(); i++) {
                                        Thread.sleep(500L);
                                    }
                                    if (!isNetworkConnected()) {
                                        throw new RuntimeException("Wi-Fi 연결 시간 초과");
                                    }
                                    Thread.sleep(400L);
                                }
                                final List<WeatherService.CityCandidate> found = WeatherService.searchCities(q);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing()) return;
                                        if (found.isEmpty()) {
                                            Toast.makeText(MainActivity.this, "검색 결과가 없습니다.", Toast.LENGTH_SHORT).show();
                                            if (needAutoWifi) scheduleWifiOffIfNeeded();
                                            return;
                                        }
                                        String[] items = new String[found.size()];
                                        for (int i = 0; i < found.size(); i++) {
                                            WeatherService.CityCandidate cc = found.get(i);
                                            items[i] = cc.displayName + (cc.detail.length() > 0 ? " (" + cc.detail + ")" : "");
                                        }
                                        new AlertDialog.Builder(MainActivity.this)
                                            .setTitle("검색 결과 선택")
                                            .setItems(items, new DialogInterface.OnClickListener() {
                                                @Override
                                                public void onClick(DialogInterface d2, int idx) {
                                                    WeatherService.CityCandidate chosen = found.get(idx);
                                                    selectCity(new CityPreset(chosen.displayName, chosen.lat, chosen.lon));
                                                }
                                            })
                                            .setNegativeButton("취소", new DialogInterface.OnClickListener() {
                                                @Override
                                                public void onClick(DialogInterface d2, int which2) {
                                                    if (needAutoWifi) scheduleWifiOffIfNeeded();
                                                }
                                            })
                                            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                                                @Override
                                                public void onCancel(DialogInterface d2) {
                                                    if (needAutoWifi) scheduleWifiOffIfNeeded();
                                                }
                                            })
                                            .show();
                                    }
                                });
                            } catch (Throwable t) {
                                Log.e(TAG, "city search failed", t);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        Toast.makeText(MainActivity.this, "검색 실패 (네트워크 확인)", Toast.LENGTH_SHORT).show();
                                        if (needAutoWifi) scheduleWifiOffIfNeeded();
                                    }
                                });
                            }
                        }
                    }).start();
                }
            })
            .setNegativeButton("취소", null)
            .show();
    }

    private void showManualCoordDialog() {
        if (isFinishing()) return;
        float dp = getResources().getDisplayMetrics().density;
        int pad = Math.round(16f * dp);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(pad, pad, pad, pad);

        final EditText etName = new EditText(this);
        etName.setHint("표시 이름 (예: 우리동네)");
        etName.setText(currentCity.name);
        lay.addView(etName);

        final EditText etLat = new EditText(this);
        etLat.setHint("위도 (예: 37.5665)");
        etLat.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        etLat.setText(String.format(Locale.US, "%.4f", currentCity.lat));
        lay.addView(etLat);

        final EditText etLon = new EditText(this);
        etLon.setHint("경도 (예: 126.9780)");
        etLon.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        etLon.setText(String.format(Locale.US, "%.4f", currentCity.lon));
        lay.addView(etLon);

        new AlertDialog.Builder(this)
            .setTitle("위도 · 경도 직접 입력")
            .setView(lay)
            .setPositiveButton("적용", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    try {
                        String nm = etName.getText().toString().trim();
                        if (nm.length() == 0) nm = "사용자 지정";
                        double lat = Double.parseDouble(etLat.getText().toString().trim());
                        double lon = Double.parseDouble(etLon.getText().toString().trim());
                        selectCity(new CityPreset(nm, lat, lon));
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, "올바른 숫자를 입력하세요.", Toast.LENGTH_SHORT).show();
                    }
                }
            })
            .setNegativeButton("취소", null)
            .show();
    }

    private void showSettingsMenu() {
        if (isFinishing()) return;
        boolean keepOn = CityPreset.isKeepScreenOn(this);
        boolean is24 = CityPreset.isUse24h(this);
        boolean autoWifi = CityPreset.isAutoWifiPowerSave(this);
        int rMin = CityPreset.getRefreshMin(this);
        String rLabel;
        if (rMin <= 0) rLabel = "수동";
        else if (rMin >= 60 && rMin % 60 == 0) rLabel = (rMin / 60) + "시간마다";
        else rLabel = rMin + "분마다";

        String[] items = new String[] {
            "지역 변경 (현재: " + currentCity.name + ")",
            "지금 날씨 새로고침 + 잔상 제거",
            "절전 Wi-Fi (수신 후 자동 끄기): " + (autoWifi ? "ON" : "OFF"),
            "날씨 갱신 주기: " + rLabel,
            "화면 켜짐 유지: " + (keepOn ? "ON" : "OFF"),
            "시간 표시 형식: " + (is24 ? "24시간 (19:58)" : "12시간 (오후 7:58)"),
            "조명 · 색온도 조절",
            "앱 종료"
        };

        new AlertDialog.Builder(this)
            .setTitle("탁상 시계 설정")
            .setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which == 0) {
                        showCitySelectorDialog();
                    } else if (which == 1) {
                        lastAttemptMs = 0L;
                        requestWeatherRefresh(true);
                    } else if (which == 2) {
                        boolean next = !CityPreset.isAutoWifiPowerSave(MainActivity.this);
                        CityPreset.setAutoWifiPowerSave(MainActivity.this, next);
                        updateWeatherStatus(currentWeather == null);
                        Toast.makeText(MainActivity.this, "절전 Wi-Fi 자동 제어: " + (next ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    } else if (which == 3) {
                        showRefreshIntervalDialog();
                    } else if (which == 4) {
                        boolean next = !CityPreset.isKeepScreenOn(MainActivity.this);
                        CityPreset.setKeepScreenOn(MainActivity.this, next);
                        applyScreenFlags();
                        Toast.makeText(MainActivity.this, "화면 켜짐 유지: " + (next ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    } else if (which == 5) {
                        boolean next = !CityPreset.isUse24h(MainActivity.this);
                        CityPreset.setUse24h(MainActivity.this, next);
                        dashboardView.setUse24h(next);
                    } else if (which == 6) {
                        showLightControlDialog();
                    } else if (which == 7) {
                        exitAppCompletely();
                    }
                }
            })
            .setNegativeButton("닫기", null)
            .show();
    }

    private void showRefreshIntervalDialog() {
        if (isFinishing()) return;
        final int[] vals = new int[] { 30, 60, 180, 360, 0 };
        String[] labels = new String[] { "30분마다", "1시간마다 (권장)", "3시간마다", "6시간마다", "수동 (시계 전용 · 네트워크 끔)" };
        new AlertDialog.Builder(this)
            .setTitle("날씨 자동 갱신 주기")
            .setItems(labels, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    CityPreset.setRefreshMin(MainActivity.this, vals[which]);
                    Toast.makeText(MainActivity.this, "갱신 주기 변경됨", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("취소", null)
            .show();
    }

    private int clamp(int v, int min, int max) {
        if (v < min) return min;
        if (v > max) return max;
        return v;
    }

    private int getSysBright() {
        try {
            ContentResolver cr = getContentResolver();
            if (Settings.System.getInt(cr, "front_light_switch", 1) == 0) return 0;
            return clamp(Math.round(Settings.System.getInt(cr, "screen_brightness", 100) * 100f / 255f), 0, 100);
        } catch (Throwable t) {
            return 39;
        }
    }

    private void setSysBright(int pct) {
        try {
            int b = clamp(pct, 0, 100);
            int sysB = clamp(Math.round(b * 255f / 100f), 0, 255);
            ContentResolver cr = getContentResolver();
            if (b == 0) {
                Settings.System.putInt(cr, "screen_brightness", 0);
                Settings.System.putInt(cr, "front_light_switch", 0);
            } else {
                Settings.System.putInt(cr, "front_light_switch", 1);
                Settings.System.putInt(cr, "screen_brightness", sysB);
            }
        } catch (Throwable t) {
            Log.e(TAG, "setSysBright failed", t);
        }
    }

    private int getSysColor() {
        try {
            int sysC = Settings.System.getInt(getContentResolver(), "screen_brightness_color", 50);
            return clamp(Math.round((100 - clamp(sysC, 0, 100)) / 10f), 0, 10);
        } catch (Throwable t) {
            return 5;
        }
    }

    private void setSysColor(int val) {
        try {
            int c = clamp(val, 0, 10);
            Settings.System.putInt(getContentResolver(), "screen_brightness_color", clamp(100 - c * 10, 0, 100));
        } catch (Throwable t) {
            Log.e(TAG, "setSysColor failed", t);
        }
    }

    private void showLightControlDialog() {
        if (isFinishing()) return;
        float dp = getResources().getDisplayMetrics().density;
        int pad = Math.round(18f * dp);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        final TextView tvB = new TextView(this);
        int curB = getSysBright();
        tvB.setText("밝기: " + (curB == 0 ? "꺼짐" : (curB + "%")));
        tvB.setTextSize(17f);
        root.addView(tvB);

        final SeekBar sbB = new SeekBar(this);
        sbB.setMax(100);
        sbB.setProgress(curB);
        root.addView(sbB);

        LinearLayout rowB = new LinearLayout(this);
        Button btnOff = new Button(this); btnOff.setText("끄기");
        Button btnBm = new Button(this); btnBm.setText("-5");
        Button btnBp = new Button(this); btnBp.setText("+5");
        LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rowB.addView(btnOff, lpB); rowB.addView(btnBm, lpB); rowB.addView(btnBp, lpB);
        root.addView(rowB);

        final TextView tvC = new TextView(this);
        int curC = getSysColor();
        tvC.setText("색온도: " + curC + " / 10");
        tvC.setTextSize(17f);
        tvC.setPadding(0, Math.round(14f * dp), 0, 0);
        root.addView(tvC);

        final SeekBar sbC = new SeekBar(this);
        sbC.setMax(10);
        sbC.setProgress(curC);
        root.addView(sbC);

        LinearLayout rowC = new LinearLayout(this);
        Button btnCm = new Button(this); btnCm.setText("-1");
        Button btnCp = new Button(this); btnCp.setText("+1");
        rowC.addView(btnCm, lpB); rowC.addView(btnCp, lpB);
        root.addView(rowC);

        sbB.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tvB.setText("밝기: " + (p == 0 ? "꺼짐" : (p + "%")));
                setSysBright(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        sbC.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tvC.setText("색온도: " + p + " / 10");
                setSysColor(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        btnOff.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sbB.setProgress(0); } });
        btnBm.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sbB.setProgress(clamp(sbB.getProgress() - 5, 0, 100)); } });
        btnBp.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sbB.setProgress(clamp(sbB.getProgress() + 5, 0, 100)); } });
        btnCm.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sbC.setProgress(clamp(sbC.getProgress() - 1, 0, 10)); } });
        btnCp.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sbC.setProgress(clamp(sbC.getProgress() + 1, 0, 10)); } });

        new AlertDialog.Builder(this)
            .setTitle("조명 · 색온도 조절")
            .setView(root)
            .setPositiveButton("닫기", null)
            .show();
    }
}
