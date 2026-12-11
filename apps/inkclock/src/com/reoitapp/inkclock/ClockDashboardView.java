package com.reoitapp.inkclock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class ClockDashboardView extends View {
    public interface OnActionListener {
        void onCityAreaTapped();
        void onDashboardTapped();
        void onDashboardLongPressed();
    }

    private static final TimeZone KST = TimeZone.getTimeZone("Asia/Seoul");

    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pClock = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSubtle = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Typeface tfRegular;
    private Typeface tfBold;
    private Typeface tfClockBold;

    private String cityName = "서울";
    private boolean use24h = true;
    private int batteryPct = -1;
    private boolean batteryCharging = false;
    private WeatherService.WeatherData weatherData = null;
    private String statusText = "날씨 불러오는 중";

    private boolean flashBlack = false;
    private final RectF cityHitRect = new RectF();
    private OnActionListener actionListener;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean touchDown = false;
    private boolean longPressFired = false;
    private float downX = 0f;
    private float downY = 0f;
    private final int touchSlop;

    private final Runnable longPressTask = new Runnable() {
        @Override
        public void run() {
            if (touchDown && actionListener != null) {
                longPressFired = true;
                actionListener.onDashboardLongPressed();
            }
        }
    };

    public ClockDashboardView(Context ctx) {
        super(ctx);
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        try {
            tfRegular = Typeface.createFromAsset(ctx.getAssets(), "fonts/MaruBuri-Regular.ttf");
            tfBold = Typeface.createFromAsset(ctx.getAssets(), "fonts/MaruBuri-Bold.ttf");
        } catch (Throwable t) {
            tfRegular = Typeface.DEFAULT;
            tfBold = Typeface.DEFAULT_BOLD;
        }
        tfClockBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

        pText.setColor(Color.BLACK);
        pClock.setColor(Color.BLACK);
        pClock.setTypeface(tfClockBold);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(Color.BLACK);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setColor(Color.BLACK);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pSubtle.setStyle(Paint.Style.STROKE);
        pSubtle.setColor(0xFF888888);
    }

    public void setOnActionListener(OnActionListener l) {
        this.actionListener = l;
    }

    public void setCityName(String name) {
        this.cityName = name;
        invalidate();
    }

    public void setUse24h(boolean use24h) {
        this.use24h = use24h;
        invalidate();
    }

    public void setBattery(int pct, boolean charging) {
        this.batteryPct = pct;
        this.batteryCharging = charging;
        invalidate();
    }

    public void setWeather(WeatherService.WeatherData wd, String status) {
        this.weatherData = wd;
        this.statusText = status;
        invalidate();
    }

    public void setStatusText(String status) {
        this.statusText = status;
        invalidate();
    }

    public void triggerAntiGhostFlash() {
        flashBlack = true;
        invalidate();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                flashBlack = false;
                invalidate();
            }
        }, 180L);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchDown = true;
            longPressFired = false;
            downX = ev.getX();
            downY = ev.getY();
            handler.removeCallbacks(longPressTask);
            handler.postDelayed(longPressTask, 550L);
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (touchDown) {
                float dx = Math.abs(ev.getX() - downX);
                float dy = Math.abs(ev.getY() - downY);
                if (dx > touchSlop || dy > touchSlop) {
                    handler.removeCallbacks(longPressTask);
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            handler.removeCallbacks(longPressTask);
            if (touchDown && !longPressFired && actionListener != null) {
                float x = ev.getX();
                float y = ev.getY();
                float dx = Math.abs(x - downX);
                float dy = Math.abs(y - downY);
                if (dx <= touchSlop * 2f && dy <= touchSlop * 2f) {
                    if (cityHitRect.contains(x, y)) {
                        actionListener.onCityAreaTapped();
                    } else {
                        actionListener.onDashboardTapped();
                    }
                }
            }
            touchDown = false;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            touchDown = false;
            handler.removeCallbacks(longPressTask);
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private String fmtTemp(double v) {
        if (Double.isNaN(v)) return "—";
        return Math.round(v) + "°";
    }

    private float baselineCenterY(Paint p, float centerY) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return centerY - (fm.ascent + fm.descent) * 0.5f;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (flashBlack) {
            c.drawColor(Color.BLACK);
            return;
        }
        c.drawColor(Color.WHITE);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padX = w * 0.06f;
        float contentW = w - padX * 2f;

        Date now = new Date();
        SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy년 M월 d일 (E)", Locale.KOREA);
        dateFmt.setTimeZone(KST);
        String dateStr = dateFmt.format(now);

        SimpleDateFormat hmFmt = new SimpleDateFormat(use24h ? "HH:mm" : "h:mm", Locale.US);
        hmFmt.setTimeZone(KST);
        String clockStr = hmFmt.format(now);

        String ampmStr = "";
        if (!use24h) {
            SimpleDateFormat apFmt = new SimpleDateFormat("a", Locale.KOREA);
            ampmStr = apFmt.format(now);
            apFmt.setTimeZone(KST);
            ampmStr = apFmt.format(now);
        }

        // 1. 상단 메타 바 (날짜 | 지역 버튼 | 배터리)
        float metaY = h * 0.052f;
        pText.setTypeface(tfBold);
        pText.setColor(Color.BLACK);
        pText.setTextSize(w * 0.035f);
        pText.setTextAlign(Paint.Align.LEFT);
        c.drawText(dateStr, padX, baselineCenterY(pText, metaY), pText);

        String batStr = (batteryPct >= 0) ? ((batteryCharging ? "충전 " : "") + batteryPct + "%") : "";
        float batW = 0f;
        if (batStr.length() > 0) {
            pText.setTextAlign(Paint.Align.RIGHT);
            c.drawText(batStr, w - padX, baselineCenterY(pText, metaY), pText);
            batW = pText.measureText(batStr) + w * 0.024f;
        }

        pText.setTextSize(w * 0.034f);
        float chipTextW = pText.measureText(cityName);
        float triSize = w * 0.015f;
        float triGap = w * 0.014f;
        float chipPadX = w * 0.022f;
        float chipH = w * 0.060f;
        float chipRight = w - padX - batW;
        float chipLeft = chipRight - chipTextW - triGap - triSize - chipPadX * 2f;
        RectF chipRect = new RectF(chipLeft, metaY - chipH * 0.5f, chipRight, metaY + chipH * 0.5f);
        pStroke.setStrokeWidth(Math.max(1.5f, w * 0.0022f));
        c.drawRoundRect(chipRect, w * 0.012f, w * 0.012f, pStroke);
        pText.setTextAlign(Paint.Align.LEFT);
        c.drawText(cityName, chipLeft + chipPadX, baselineCenterY(pText, chipRect.centerY()), pText);

        // 작은 역삼각형 직접 그리기 (폰트 글리프 누락 방지)
        float triCx = chipRight - chipPadX - triSize * 0.5f;
        float triCy = chipRect.centerY();
        Path tri = new Path();
        tri.moveTo(triCx - triSize * 0.5f, triCy - triSize * 0.28f);
        tri.lineTo(triCx + triSize * 0.5f, triCy - triSize * 0.28f);
        tri.lineTo(triCx, triCy + triSize * 0.36f);
        tri.close();
        pFill.setColor(Color.BLACK);
        c.drawPath(tri, pFill);

        // 터치하기 넉넉하도록 상단 히트영역 확장
        cityHitRect.set(chipLeft - w * 0.03f, 0f, w, metaY + chipH * 1.1f);

        // 2. 대형 시계 (HH:MM)
        float clockCenterY = h * 0.195f;
        float targetClockSize = w * 0.305f;
        pClock.setTextSize(targetClockSize);
        float maxClockW = use24h ? contentW : contentW * 0.84f;
        float measuredClock = pClock.measureText(clockStr);
        if (measuredClock > maxClockW) {
            targetClockSize = targetClockSize * (maxClockW / measuredClock);
            pClock.setTextSize(targetClockSize);
            measuredClock = pClock.measureText(clockStr);
        }

        if (use24h) {
            pClock.setTextAlign(Paint.Align.CENTER);
            c.drawText(clockStr, w * 0.5f, baselineCenterY(pClock, clockCenterY), pClock);
        } else {
            pText.setTypeface(tfBold);
            pText.setTextSize(w * 0.045f);
            float apW = pText.measureText(ampmStr) + w * 0.02f;
            float totalW = apW + measuredClock;
            float startX = (w - totalW) * 0.5f;
            pText.setTextAlign(Paint.Align.LEFT);
            c.drawText(ampmStr, startX, baselineCenterY(pText, clockCenterY + targetClockSize * 0.18f), pText);
            pClock.setTextAlign(Paint.Align.LEFT);
            c.drawText(clockStr, startX + apW, baselineCenterY(pClock, clockCenterY), pClock);
        }

        // 3. 굵은 구분선 + 현재 날씨
        float line1Y = h * 0.315f;
        pFill.setColor(Color.BLACK);
        c.drawRect(padX, line1Y, w - padX, line1Y + Math.max(3f, w * 0.0045f), pFill);

        float curWeatherCenterY = h * 0.382f;
        String curTempStr = weatherData != null ? fmtTemp(weatherData.currentTemp) : "—";
        String curStateStr = weatherData != null ? weatherData.currentState : "날씨 확인 중";
        String curIcon = weatherData != null ? weatherData.currentIcon : "unknown";
        String minMaxStr = "";
        if (weatherData != null && (!Double.isNaN(weatherData.minTemp) || !Double.isNaN(weatherData.maxTemp))) {
            minMaxStr = "최저 " + fmtTemp(weatherData.minTemp) + " / 최고 " + fmtTemp(weatherData.maxTemp);
        }

        // 좌측: 큰 온도 + 아이콘, 우측: 날씨 상태 + 최저/최고
        float leftAnchorX = padX + w * 0.02f;
        pClock.setTextSize(w * 0.145f);
        pClock.setTextAlign(Paint.Align.LEFT);
        c.drawText(curTempStr, leftAnchorX, baselineCenterY(pClock, curWeatherCenterY), pClock);
        float tempW = pClock.measureText(curTempStr);

        float iconSize = w * 0.105f;
        float iconCenterX = leftAnchorX + tempW + w * 0.03f + iconSize * 0.5f;
        drawWeatherIcon(c, curIcon, iconCenterX, curWeatherCenterY, iconSize);

        float rightColX = w - padX - w * 0.01f;
        pText.setTypeface(tfBold);
        pText.setColor(Color.BLACK);
        pText.setTextAlign(Paint.Align.RIGHT);
        pText.setTextSize(w * 0.052f);
        float stateY = minMaxStr.length() > 0 ? curWeatherCenterY - h * 0.018f : curWeatherCenterY;
        c.drawText(curStateStr, rightColX, baselineCenterY(pText, stateY), pText);
        if (minMaxStr.length() > 0) {
            pText.setTypeface(tfRegular);
            pText.setColor(0xFF333333);
            pText.setTextSize(w * 0.034f);
            c.drawText(minMaxStr, rightColX, baselineCenterY(pText, curWeatherCenterY + h * 0.022f), pText);
        }

        // 강수 배너
        float bannerTop = h * 0.448f;
        float bannerBot = h * 0.502f;
        RectF bannerRect = new RectF(padX, bannerTop, w - padX, bannerBot);
        boolean wet = weatherData != null && weatherData.hasPrecipitation;
        String precipStr = weatherData != null ? weatherData.precipSummary : "오늘 비·눈 확인 중";
        if (wet) {
            pFill.setColor(Color.BLACK);
            c.drawRoundRect(bannerRect, w * 0.01f, w * 0.01f, pFill);
            pText.setColor(Color.WHITE);
        } else {
            pStroke.setStrokeWidth(Math.max(1.5f, w * 0.002f));
            c.drawRoundRect(bannerRect, w * 0.01f, w * 0.01f, pStroke);
            pText.setColor(Color.BLACK);
        }
        pText.setTypeface(tfBold);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTextSize(w * 0.036f);
        c.drawText(precipStr, bannerRect.centerX(), baselineCenterY(pText, bannerRect.centerY()), pText);

        // 4. 3시간 간격 4단 타임라인
        float line2Y = h * 0.524f;
        pSubtle.setStrokeWidth(Math.max(1f, w * 0.0015f));
        c.drawLine(padX, line2Y, w - padX, line2Y, pSubtle);

        float tlTop = h * 0.538f;
        float tlBot = h * 0.720f;
        float colW = contentW / 4f;
        for (int i = 0; i < 4; i++) {
            float colLeft = padX + colW * i;
            float cx = colLeft + colW * 0.5f;
            if (i > 0) {
                c.drawLine(colLeft, tlTop + h * 0.01f, colLeft, tlBot - h * 0.01f, pSubtle);
            }
            WeatherService.ForecastSlot slot = (weatherData != null && weatherData.slots != null) ? weatherData.slots[i] : null;
            String lbl = slot != null ? slot.label : (i == 0 ? "지금" : "+" + (i * 3) + "시간");
            String hr = (slot != null && slot.hourLabel != null) ? slot.hourLabel : "";
            String tStr = slot != null ? fmtTemp(slot.temp) : "—";
            String stStr = slot != null ? slot.state : "확인 중";
            String icStr = slot != null ? slot.icon : "unknown";

            pText.setColor(Color.BLACK);
            pText.setTypeface(tfBold);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(w * 0.032f);
            c.drawText(lbl, cx, baselineCenterY(pText, tlTop + h * 0.018f), pText);

            if (hr.length() > 0 && i > 0) {
                pText.setTypeface(tfRegular);
                pText.setColor(0xFF444444);
                pText.setTextSize(w * 0.025f);
                c.drawText(hr, cx, baselineCenterY(pText, tlTop + h * 0.044f), pText);
            } else if (i == 0 && hr.length() > 0) {
                pText.setTypeface(tfRegular);
                pText.setColor(0xFF444444);
                pText.setTextSize(w * 0.025f);
                c.drawText(hr, cx, baselineCenterY(pText, tlTop + h * 0.044f), pText);
            }

            drawWeatherIcon(c, icStr, cx, tlTop + h * 0.088f, w * 0.068f);

            pClock.setTextAlign(Paint.Align.CENTER);
            pClock.setTextSize(w * 0.048f);
            c.drawText(tStr, cx, baselineCenterY(pClock, tlTop + h * 0.138f), pClock);

            pText.setTypeface(tfRegular);
            pText.setColor(Color.BLACK);
            pText.setTextSize(w * 0.028f);
            if (pText.measureText(stStr) > colW * 0.90f) {
                pText.setTextSize(w * 0.024f);
            }
            c.drawText(stStr, cx, baselineCenterY(pText, tlTop + h * 0.168f), pText);
        }

        // 5. 어제 같은 시간대 비교
        float line3Y = h * 0.736f;
        pFill.setColor(Color.BLACK);
        c.drawRect(padX, line3Y, w - padX, line3Y + Math.max(2f, w * 0.0028f), pFill);

        float cmpHeadY = h * 0.766f;
        pText.setTypeface(tfBold);
        pText.setColor(Color.BLACK);
        pText.setTextAlign(Paint.Align.LEFT);
        pText.setTextSize(w * 0.036f);
        c.drawText("어제 같은 시간대 비교", padX, baselineCenterY(pText, cmpHeadY), pText);

        String diffStr = weatherData != null ? weatherData.diffText : "";
        if (diffStr.length() > 0) {
            pText.setTextAlign(Paint.Align.RIGHT);
            pText.setTextSize(w * 0.036f);
            c.drawText(diffStr, w - padX, baselineCenterY(pText, cmpHeadY), pText);
        }

        float cmpMidY = h * 0.842f;
        float midX = w * 0.5f;
        pSubtle.setStrokeWidth(Math.max(1f, w * 0.0018f));
        c.drawLine(midX, h * 0.794f, midX, h * 0.892f, pSubtle);

        // 좌측: 어제
        String yTemp = weatherData != null ? fmtTemp(weatherData.yesterdayTemp) : "—";
        String yState = weatherData != null ? weatherData.yesterdayState : "확인 중";
        drawCompareColumn(c, padX + w * 0.015f, midX - padX - w * 0.025f, cmpMidY, w, h, "어제", yTemp, yState);

        // 우측: 오늘
        String tTemp = weatherData != null ? fmtTemp(weatherData.todayCompareTemp) : "—";
        String tState = weatherData != null ? weatherData.todayCompareState : "확인 중";
        drawCompareColumn(c, midX + padX * 0.45f, midX - padX - w * 0.025f, cmpMidY, w, h, "오늘", tTemp, tState);

        // 6. 하단 푸터
        float line4Y = h * 0.916f;
        c.drawLine(padX, line4Y, w - padX, line4Y, pSubtle);

        float footY = h * 0.952f;
        pText.setTypeface(tfRegular);
        pText.setColor(0xFF333333);
        pText.setTextSize(w * 0.027f);
        pText.setTextAlign(Paint.Align.LEFT);
        c.drawText(statusText, padX, baselineCenterY(pText, footY), pText);

        pText.setTextAlign(Paint.Align.RIGHT);
        c.drawText("지역 탭: 변경 · 화면 탭: 설정", w - padX, baselineCenterY(pText, footY), pText);
    }

    private void drawCompareColumn(Canvas c, float x, float colW, float cy, int w, int h,
                                   String tag, String tempStr, String stateStr) {
        pClock.setTextAlign(Paint.Align.LEFT);
        pClock.setTextSize(w * 0.095f);
        c.drawText(tempStr, x, baselineCenterY(pClock, cy), pClock);
        float tw = pClock.measureText(tempStr);

        float infoX = x + tw + w * 0.025f;
        float maxInfoW = Math.max(w * 0.1f, (x + colW) - infoX);

        pText.setTypeface(tfRegular);
        pText.setColor(0xFF444444);
        pText.setTextAlign(Paint.Align.LEFT);
        pText.setTextSize(w * 0.030f);
        c.drawText(tag, infoX, baselineCenterY(pText, cy - h * 0.017f), pText);

        pText.setTypeface(tfBold);
        pText.setColor(Color.BLACK);
        pText.setTextSize(w * 0.035f);
        if (pText.measureText(stateStr) > maxInfoW) {
            pText.setTextSize(w * 0.029f);
        }
        c.drawText(stateStr, infoX, baselineCenterY(pText, cy + h * 0.017f), pText);
    }

    private void drawWeatherIcon(Canvas c, String kind, float cx, float cy, float size) {
        float sw = Math.max(2f, size * 0.075f);
        pStroke.setStrokeWidth(sw);
        pStroke.setColor(Color.BLACK);
        pFill.setColor(Color.BLACK);

        if ("sun".equals(kind)) {
            float r = size * 0.23f;
            c.drawCircle(cx, cy, r, pStroke);
            for (int a = 0; a < 8; a++) {
                double rad = a * Math.PI / 4.0;
                float r1 = r + size * 0.09f;
                float r2 = r + size * 0.21f;
                c.drawLine(
                    cx + (float) Math.cos(rad) * r1, cy + (float) Math.sin(rad) * r1,
                    cx + (float) Math.cos(rad) * r2, cy + (float) Math.sin(rad) * r2,
                    pStroke
                );
            }
            return;
        }

        if ("partly".equals(kind)) {
            float sx = cx + size * 0.16f;
            float sy = cy - size * 0.16f;
            float sr = size * 0.15f;
            c.drawCircle(sx, sy, sr, pStroke);
            for (int a = 0; a < 8; a++) {
                double rad = a * Math.PI / 4.0;
                float r1 = sr + size * 0.06f;
                float r2 = sr + size * 0.13f;
                c.drawLine(
                    sx + (float) Math.cos(rad) * r1, sy + (float) Math.sin(rad) * r1,
                    sx + (float) Math.cos(rad) * r2, sy + (float) Math.sin(rad) * r2,
                    pStroke
                );
            }
            drawCloudShape(c, cx - size * 0.06f, cy + size * 0.10f, size * 0.82f, true);
            return;
        }

        if ("cloud".equals(kind)) {
            drawCloudShape(c, cx, cy + size * 0.04f, size * 0.92f, false);
            return;
        }

        if ("fog".equals(kind)) {
            for (int i = -1; i <= 1; i++) {
                float ly = cy + i * size * 0.18f;
                c.drawLine(cx - size * 0.34f, ly, cx + size * 0.34f, ly, pStroke);
            }
            return;
        }

        if ("rain".equals(kind)) {
            drawCloudShape(c, cx, cy - size * 0.09f, size * 0.85f, false);
            float y1 = cy + size * 0.19f;
            float y2 = cy + size * 0.36f;
            for (int i = -1; i <= 1; i++) {
                float dx = i * size * 0.19f;
                c.drawLine(cx + dx + size * 0.03f, y1, cx + dx - size * 0.06f, y2, pStroke);
            }
            return;
        }

        if ("snow".equals(kind)) {
            drawCloudShape(c, cx, cy - size * 0.09f, size * 0.85f, false);
            float sy = cy + size * 0.27f;
            for (int i = -1; i <= 1; i++) {
                float sx = cx + i * size * 0.21f;
                c.drawCircle(sx, sy + (i == 0 ? size * 0.05f : 0f), size * 0.05f, pFill);
            }
            return;
        }

        if ("mixed".equals(kind)) {
            drawCloudShape(c, cx, cy - size * 0.09f, size * 0.85f, false);
            c.drawLine(cx - size * 0.14f, cy + size * 0.19f, cx - size * 0.22f, cy + size * 0.35f, pStroke);
            c.drawCircle(cx + size * 0.14f, cy + size * 0.28f, size * 0.055f, pFill);
            return;
        }

        if ("thunder".equals(kind)) {
            drawCloudShape(c, cx, cy - size * 0.11f, size * 0.85f, false);
            Path bolt = new Path();
            bolt.moveTo(cx + size * 0.03f, cy + size * 0.12f);
            bolt.lineTo(cx - size * 0.08f, cy + size * 0.26f);
            bolt.lineTo(cx + size * 0.04f, cy + size * 0.26f);
            bolt.lineTo(cx - size * 0.05f, cy + size * 0.42f);
            c.drawPath(bolt, pStroke);
            return;
        }

        // unknown
        c.drawCircle(cx, cy, size * 0.22f, pStroke);
    }

    private void drawCloudShape(Canvas c, float cx, float cy, float w, boolean fillWhite) {
        float baseW = w * 0.72f;
        float baseH = w * 0.28f;
        float baseLeft = cx - baseW * 0.5f;
        float baseTop = cy - baseH * 0.3f;
        RectF base = new RectF(baseLeft, baseTop, baseLeft + baseW, baseTop + baseH);

        float r1 = w * 0.18f;
        float r2 = w * 0.13f;
        float c1x = cx - w * 0.05f;
        float c1y = baseTop - w * 0.02f;
        float c2x = cx + w * 0.17f;
        float c2y = baseTop + w * 0.04f;
        float c3x = cx - w * 0.21f;
        float c3y = baseTop + w * 0.06f;

        if (fillWhite) {
            pFill.setColor(Color.WHITE);
            c.drawCircle(c1x, c1y, r1, pFill);
            c.drawCircle(c2x, c2y, r2, pFill);
            c.drawCircle(c3x, c3y, r2 * 0.9f, pFill);
            c.drawRoundRect(base, baseH * 0.5f, baseH * 0.5f, pFill);
            pFill.setColor(Color.BLACK);
        }

        float sw = pStroke.getStrokeWidth();
        // 바깥 윤곽선
        c.drawArc(new RectF(c1x - r1, c1y - r1, c1x + r1, c1y + r1), 175f, 190f, false, pStroke);
        c.drawArc(new RectF(c2x - r2, c2y - r2, c2x + r2, c2y + r2), 255f, 195f, false, pStroke);
        c.drawArc(new RectF(c3x - r2 * 0.9f, c3y - r2 * 0.9f, c3x + r2 * 0.9f, c3y + r2 * 0.9f), 95f, 185f, false, pStroke);
        c.drawLine(c3x, base.bottom, c2x + r2 * 0.25f, base.bottom, pStroke);
        pStroke.setStrokeWidth(sw);
    }
}
