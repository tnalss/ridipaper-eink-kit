package com.reoitapp.inkbt;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private static final String TAG = "InkBT";
    private static final int PROFILE_INPUT_DEVICE = 4; // BluetoothProfile.INPUT_DEVICE (API 19 hidden)
    private static final String ACTION_INPUT_CONNECTION_STATE_CHANGED =
            "android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED";
    private static final long LE_SCAN_DURATION_MS = 5000L;

    private static final int COLOR_BG = Color.WHITE;
    private static final int COLOR_FG = Color.BLACK;
    private static final int COLOR_SUB = Color.parseColor("#444444");
    private static final int COLOR_MUTED = Color.parseColor("#888888");
    private static final int COLOR_SOFT_BG = Color.parseColor("#F2F2F2");

    private BluetoothAdapter adapter;
    private BluetoothProfile inputProxy;
    private BluetoothProfile a2dpProxy;
    private BluetoothProfile headsetProxy;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, DiscoveredItem> discoveredMap = new LinkedHashMap<String, DiscoveredItem>();

    private boolean receiverRegistered = false;
    private boolean userRequestedScan = false;
    private boolean isClassicScanning = false;
    private boolean isLeScanning = false;
    private boolean autoScanPendingOnEnable = false;
    private boolean renderScheduled = false;

    private TextView statusView;
    private Button toggleBtn;
    private Button scanBtn;
    private Button bleScanBtn;
    private Button refreshBtn;
    private Button closeBtn;
    private LinearLayout listContainer;

    private static final class DiscoveredItem {
        final BluetoothDevice device;
        String name;
        int rssi;
        boolean isBle;

        DiscoveredItem(BluetoothDevice device, String name, int rssi, boolean isBle) {
            this.device = device;
            this.name = name;
            this.rssi = rssi;
            this.isBle = isBle;
        }
    }

    private final Runnable leStopRunnable = new Runnable() {
        @Override
        public void run() {
            stopLeScanOnly();
            userRequestedScan = false;
            updateHeaderAndButtons();
            renderLists();
        }
    };

    private final Runnable debouncedRenderRunnable = new Runnable() {
        @Override
        public void run() {
            renderScheduled = false;
            if (!isFinishing()) {
                renderLists();
            }
        }
    };

    @SuppressWarnings("deprecation")
    private final BluetoothAdapter.LeScanCallback leScanCallback = new BluetoothAdapter.LeScanCallback() {
        @Override
        public void onLeScan(final BluetoothDevice device, final int rssi, byte[] scanRecord) {
            if (device == null) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || !isLeScanning) {
                        return;
                    }
                    if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
                        return;
                    }
                    upsertDiscovered(device, rssi, true);
                    scheduleDebouncedRender();
                }
            });
        }
    };

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile == PROFILE_INPUT_DEVICE) {
                inputProxy = proxy;
            } else if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = proxy;
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = proxy;
            }
            if (!isFinishing()) {
                renderLists();
            }
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == PROFILE_INPUT_DEVICE) {
                inputProxy = null;
            } else if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = null;
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = null;
            }
            if (!isFinishing()) {
                renderLists();
            }
        }
    };

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_ON) {
                    bindProfiles();
                    updateHeaderAndButtons();
                    renderLists();
                    if (autoScanPendingOnEnable) {
                        autoScanPendingOnEnable = false;
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (!isFinishing() && safeIsEnabled()) {
                                    startScanFlow();
                                }
                            }
                        }, 300L);
                    }
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    autoScanPendingOnEnable = false;
                    stopAllScans(false);
                    discoveredMap.clear();
                    updateHeaderAndButtons();
                    renderLists();
                } else {
                    updateHeaderAndButtons();
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_STARTED.equals(action)) {
                isClassicScanning = true;
                updateHeaderAndButtons();
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                isClassicScanning = false;
                userRequestedScan = false;
                updateHeaderAndButtons();
                renderLists();
            } else if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device != null && device.getBondState() != BluetoothDevice.BOND_BONDED) {
                    short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                    upsertDiscovered(device, rssi == Short.MIN_VALUE ? 0 : (int) rssi, false);
                    scheduleDebouncedRender();
                }
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)) {
                final BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
                int prevState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR);
                if (device != null) {
                    if (bondState == BluetoothDevice.BOND_BONDED) {
                        discoveredMap.remove(device.getAddress());
                        showToast(safeDeviceName(device) + " 페어링 완료");
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (!isFinishing() && safeIsEnabled()) {
                                    if (!isAnyProfileConnectedOrConnecting(device)) {
                                        connectDevice(device);
                                    }
                                    renderLists();
                                }
                            }
                        }, 450L);
                    } else if (bondState == BluetoothDevice.BOND_NONE && prevState == BluetoothDevice.BOND_BONDING) {
                        showToast(safeDeviceName(device) + " 페어링 실패 또는 취소됨");
                    }
                }
                renderLists();
            } else if (ACTION_INPUT_CONNECTION_STATE_CHANGED.equals(action)
                    || BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(action)
                    || BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED.equals(action)) {
                renderLists();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        adapter = BluetoothAdapter.getDefaultAdapter();
        buildUi();

        if (adapter == null) {
            statusView.setText("블루투스를 지원하지 않는 기기입니다.");
            toggleBtn.setEnabled(false);
            scanBtn.setEnabled(false);
            refreshBtn.setEnabled(false);
            renderLists();
            return;
        }

        registerBtReceiver();
        bindProfiles();
        updateHeaderAndButtons();
        renderLists();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            bindProfiles();
            updateHeaderAndButtons();
            renderLists();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 주의: createBond() 중 시스템 페어링 팝업이 뜰 때도 onStop/onUserLeaveHint가 호출되므로
        // 여기서는 finish() 하지 않고 진행 중인 스캔만 정리한다.
        stopAllScans(false);
        updateHeaderAndButtons();
    }

    @Override
    public void onBackPressed() {
        closeCleanly();
    }

    @Override
    protected void onDestroy() {
        stopAllScans(false);
        handler.removeCallbacksAndMessages(null);
        if (receiverRegistered) {
            try {
                unregisterReceiver(btReceiver);
            } catch (Exception ignored) {
            }
            receiverRegistered = false;
        }
        closeProfiles();
        super.onDestroy();
    }

    private void closeCleanly() {
        stopAllScans(false);
        finish();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        // 1. 상단 헤더
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleBox.setLayoutParams(titleLp);

        TextView titleView = new TextView(this);
        titleView.setText("블루투스");
        titleView.setTextColor(COLOR_FG);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(titleView);

        statusView = new TextView(this);
        statusView.setText("상태 확인 중...");
        statusView.setTextColor(COLOR_SUB);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusView.setPadding(0, dp(3), 0, 0);
        titleBox.addView(statusView);

        header.addView(titleBox);

        toggleBtn = makeActionButton("켜기", dp(100), dp(44), 15);
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggleBluetooth();
            }
        });
        header.addView(toggleBtn);
        root.addView(header);

        // 구분선
        root.addView(makeDivider(2, COLOR_FG, 0, dp(10)));

        // 2. 액션 바
        LinearLayout actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setPadding(0, 0, 0, dp(10));

        scanBtn = makeActionButton("기기 스캔", 0, dp(40), 13);
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(0, dp(40), 1.3f);
        scanLp.rightMargin = dp(8);
        scanBtn.setLayoutParams(scanLp);
        scanBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onScanButtonClick();
            }
        });
        actionBar.addView(scanBtn);

        refreshBtn = makeActionButton("새로고침", 0, dp(40), 13);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(0, dp(40), 1.0f);
        refLp.rightMargin = dp(8);
        refreshBtn.setLayoutParams(refLp);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bindProfiles();
                updateHeaderAndButtons();
                renderLists();
                showToast("목록을 새로고침했습니다.");
            }
        });
        actionBar.addView(refreshBtn);

        closeBtn = makeActionButton("닫기", 0, dp(40), 13);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(0, dp(40), 0.8f);
        closeBtn.setLayoutParams(closeLp);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeCleanly();
            }
        });
        actionBar.addView(closeBtn);

        root.addView(actionBar);

        // 3. 스크롤 목록 영역
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(scrollLp);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, 0, 0, dp(8));
        scroll.addView(listContainer);
        root.addView(scroll);

        // 4. 하단 보조 바
        root.addView(makeDivider(1, COLOR_MUTED, dp(6), dp(8)));

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);

        bleScanBtn = makeActionButton("BLE 스캔", 0, dp(38), 13);
        LinearLayout.LayoutParams bleLp = new LinearLayout.LayoutParams(0, dp(38), 1.0f);
        bleLp.rightMargin = dp(8);
        bleScanBtn.setLayoutParams(bleLp);
        bleScanBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onBleScanClick();
            }
        });
        bottomBar.addView(bleScanBtn);

        Button sysBtn = makeActionButton("기본 블루투스 설정", 0, dp(38), 13);
        sysBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1.4f));
        sysBtn.setTextColor(COLOR_SUB);
        sysBtn.setBackground(makeBox(COLOR_BG, COLOR_MUTED, 1, 6));
        sysBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSystemBluetoothSettings();
            }
        });
        bottomBar.addView(sysBtn);
        root.addView(bottomBar);

        setContentView(root);
    }

    private void registerBtReceiver() {
        if (receiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(ACTION_INPUT_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        registerReceiver(btReceiver, filter);
        receiverRegistered = true;
    }

    private void bindProfiles() {
        if (adapter == null) {
            return;
        }
        if (inputProxy == null) {
            try {
                adapter.getProfileProxy(this, profileListener, PROFILE_INPUT_DEVICE);
            } catch (Exception e) {
                Log.w(TAG, "bind INPUT_DEVICE failed: " + e);
            }
        }
        if (a2dpProxy == null) {
            try {
                adapter.getProfileProxy(this, profileListener, BluetoothProfile.A2DP);
            } catch (Exception e) {
                Log.w(TAG, "bind A2DP failed: " + e);
            }
        }
        if (headsetProxy == null) {
            try {
                adapter.getProfileProxy(this, profileListener, BluetoothProfile.HEADSET);
            } catch (Exception e) {
                Log.w(TAG, "bind HEADSET failed: " + e);
            }
        }
    }

    private void closeProfiles() {
        if (adapter == null) {
            return;
        }
        if (inputProxy != null) {
            try {
                adapter.closeProfileProxy(PROFILE_INPUT_DEVICE, inputProxy);
            } catch (Exception ignored) {
            }
            inputProxy = null;
        }
        if (a2dpProxy != null) {
            try {
                adapter.closeProfileProxy(BluetoothProfile.A2DP, a2dpProxy);
            } catch (Exception ignored) {
            }
            a2dpProxy = null;
        }
        if (headsetProxy != null) {
            try {
                adapter.closeProfileProxy(BluetoothProfile.HEADSET, headsetProxy);
            } catch (Exception ignored) {
            }
            headsetProxy = null;
        }
    }

    private void onToggleBluetooth() {
        if (adapter == null) {
            return;
        }
        int state = safeGetAdapterState();
        if (state == BluetoothAdapter.STATE_TURNING_ON || state == BluetoothAdapter.STATE_TURNING_OFF) {
            return;
        }
        if (state == BluetoothAdapter.STATE_ON) {
            autoScanPendingOnEnable = false;
            stopAllScans(false);
            boolean ok = false;
            try {
                ok = adapter.disable();
            } catch (Exception ignored) {
            }
            if (!ok) {
                showToast("블루투스를 끌 수 없습니다.");
            }
        } else {
            autoScanPendingOnEnable = true;
            boolean ok = false;
            try {
                ok = adapter.enable();
            } catch (Exception ignored) {
            }
            if (!ok) {
                autoScanPendingOnEnable = false;
                showToast("블루투스를 켤 수 없습니다.");
            }
        }
        updateHeaderAndButtons();
    }

    private void onScanButtonClick() {
        if (adapter == null) {
            return;
        }
        if (!safeIsEnabled()) {
            showToast("먼저 블루투스를 켜주세요.");
            return;
        }
        if (userRequestedScan || isClassicScanning || isLeScanning) {
            stopAllScans(true);
        } else {
            startScanFlow();
        }
    }

    private void onBleScanClick() {
        if (adapter == null) {
            return;
        }
        if (!safeIsEnabled()) {
            showToast("먼저 블루투스를 켜주세요.");
            return;
        }
        if (isLeScanning) {
            stopAllScans(true);
            return;
        }
        stopAllScans(false);
        discoveredMap.clear();
        startLeScanStep();
    }

    private void startScanFlow() {
        if (adapter == null || !safeIsEnabled()) {
            return;
        }
        stopAllScans(false);
        discoveredMap.clear();
        userRequestedScan = true;
        boolean started = false;
        try {
            started = adapter.startDiscovery();
        } catch (Exception e) {
            Log.w(TAG, "startDiscovery error: " + e);
        }
        if (started) {
            isClassicScanning = true;
            updateHeaderAndButtons();
            renderLists();
        } else {
            userRequestedScan = false;
            updateHeaderAndButtons();
            showToast("기기 스캔을 시작할 수 없습니다.");
        }
    }

    @SuppressWarnings("deprecation")
    private void startLeScanStep() {
        if (adapter == null || !safeIsEnabled()) {
            userRequestedScan = false;
            updateHeaderAndButtons();
            return;
        }
        stopLeScanOnly();
        boolean started = false;
        try {
            started = adapter.startLeScan(leScanCallback);
        } catch (Exception e) {
            Log.w(TAG, "startLeScan error: " + e);
        }
        if (started) {
            isLeScanning = true;
            updateHeaderAndButtons();
            renderLists();
            handler.removeCallbacks(leStopRunnable);
            handler.postDelayed(leStopRunnable, LE_SCAN_DURATION_MS);
        } else {
            isLeScanning = false;
            userRequestedScan = false;
            updateHeaderAndButtons();
            renderLists();
        }
    }

    private void stopAllScans(boolean refreshUi) {
        userRequestedScan = false;
        handler.removeCallbacks(leStopRunnable);
        if (adapter != null) {
            try {
                if (adapter.isDiscovering()) {
                    adapter.cancelDiscovery();
                }
            } catch (Exception ignored) {
            }
        }
        isClassicScanning = false;
        stopLeScanOnly();
        if (refreshUi && !isFinishing()) {
            updateHeaderAndButtons();
            renderLists();
        }
    }

    @SuppressWarnings("deprecation")
    private void stopLeScanOnly() {
        handler.removeCallbacks(leStopRunnable);
        if (isLeScanning && adapter != null) {
            try {
                adapter.stopLeScan(leScanCallback);
            } catch (Exception ignored) {
            }
        }
        isLeScanning = false;
    }

    private void upsertDiscovered(BluetoothDevice device, int rssi, boolean isBle) {
        String addr = device.getAddress();
        if (TextUtils.isEmpty(addr)) {
            return;
        }
        String name = safeRawName(device);
        DiscoveredItem existing = discoveredMap.get(addr);
        if (existing == null) {
            discoveredMap.put(addr, new DiscoveredItem(device, name, rssi, isBle));
        } else {
            if (!TextUtils.isEmpty(name)) {
                existing.name = name;
            }
            if (rssi != 0) {
                existing.rssi = rssi;
            }
            if (!isBle) {
                existing.isBle = false;
            }
        }
    }

    private void scheduleDebouncedRender() {
        if (renderScheduled) {
            return;
        }
        renderScheduled = true;
        handler.postDelayed(debouncedRenderRunnable, 300L);
    }

    private void updateHeaderAndButtons() {
        if (adapter == null) {
            return;
        }
        int state = safeGetAdapterState();
        if (state == BluetoothAdapter.STATE_TURNING_ON) {
            statusView.setText("켜는 중...");
            toggleBtn.setText("켜는 중");
            styleButton(toggleBtn, false, false);
            scanBtn.setText("기기 스캔");
            styleButton(scanBtn, false, false);
            bleScanBtn.setText("BLE 스캔");
            styleButton(bleScanBtn, false, false);
        } else if (state == BluetoothAdapter.STATE_TURNING_OFF) {
            statusView.setText("끄는 중...");
            toggleBtn.setText("끄는 중");
            styleButton(toggleBtn, true, false);
            scanBtn.setText("기기 스캔");
            styleButton(scanBtn, false, false);
            bleScanBtn.setText("BLE 스캔");
            styleButton(bleScanBtn, false, false);
        } else if (state == BluetoothAdapter.STATE_ON) {
            if (isClassicScanning) {
                statusView.setText("주변 기기 스캔 중...");
            } else if (isLeScanning) {
                statusView.setText("BLE 기기 스캔 중...");
            } else {
                statusView.setText("켜짐");
            }
            toggleBtn.setText("끄기");
            styleButton(toggleBtn, true, true);
            boolean scanning = userRequestedScan || isClassicScanning || isLeScanning;
            scanBtn.setText(scanning ? "스캔 중지" : "기기 스캔");
            styleButton(scanBtn, scanning, true);
            bleScanBtn.setText(isLeScanning ? "BLE 중지" : "BLE 스캔");
            styleButton(bleScanBtn, isLeScanning, true);
        } else {
            statusView.setText("꺼짐");
            toggleBtn.setText("켜기");
            styleButton(toggleBtn, false, true);
            scanBtn.setText("기기 스캔");
            styleButton(scanBtn, false, false);
            bleScanBtn.setText("BLE 스캔");
            styleButton(bleScanBtn, false, false);
        }
    }

    private void renderLists() {
        if (listContainer == null) {
            return;
        }
        listContainer.removeAllViews();

        if (adapter == null) {
            listContainer.addView(makeEmptyCard("이 기기에서는 블루투스를 사용할 수 없습니다."));
            return;
        }

        boolean enabled = safeIsEnabled();

        // 1. 등록된 기기 섹션
        List<BluetoothDevice> bondedList = new ArrayList<BluetoothDevice>();
        if (enabled) {
            try {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    bondedList.addAll(bonded);
                }
            } catch (Exception ignored) {
            }
        }
        Collections.sort(bondedList, new Comparator<BluetoothDevice>() {
            @Override
            public int compare(BluetoothDevice a, BluetoothDevice b) {
                int sa = isAnyProfileConnectedOrConnecting(a) ? 0 : 1;
                int sb = isAnyProfileConnectedOrConnecting(b) ? 0 : 1;
                if (sa != sb) {
                    return sa - sb;
                }
                return safeDeviceName(a).compareToIgnoreCase(safeDeviceName(b));
            }
        });

        listContainer.addView(makeSectionTitle("등록된 기기 (" + bondedList.size() + ")"));
        if (!enabled) {
            listContainer.addView(makeEmptyCard("블루투스를 켜면 등록된 기기를 관리할 수 있습니다."));
        } else if (bondedList.isEmpty()) {
            listContainer.addView(makeEmptyCard("등록된 기기가 없습니다."));
        } else {
            for (BluetoothDevice d : bondedList) {
                listContainer.addView(makeBondedCard(d));
            }
        }

        // 2. 주변 기기 섹션
        List<DiscoveredItem> foundList = new ArrayList<DiscoveredItem>();
        if (enabled) {
            for (DiscoveredItem item : discoveredMap.values()) {
                if (item.device.getBondState() != BluetoothDevice.BOND_BONDED) {
                    foundList.add(item);
                }
            }
        }
        Collections.sort(foundList, new Comparator<DiscoveredItem>() {
            @Override
            public int compare(DiscoveredItem a, DiscoveredItem b) {
                boolean hasA = !TextUtils.isEmpty(a.name);
                boolean hasB = !TextUtils.isEmpty(b.name);
                if (hasA != hasB) {
                    return hasA ? -1 : 1;
                }
                return Integer.compare(b.rssi, a.rssi);
            }
        });

        listContainer.addView(makeSectionTitle("주변 기기 (" + foundList.size() + ")"));
        if (!enabled) {
            listContainer.addView(makeEmptyCard("블루투스를 켠 뒤 [ 기기 스캔 ]을 눌러 검색하세요."));
        } else if (foundList.isEmpty()) {
            if (isClassicScanning || isLeScanning) {
                listContainer.addView(makeEmptyCard("주변 기기를 찾는 중입니다..."));
            } else {
                listContainer.addView(makeEmptyCard("발견된 기기가 없습니다. [ 기기 스캔 ]을 눌러 검색하세요."));
            }
        } else {
            for (DiscoveredItem item : foundList) {
                listContainer.addView(makeFoundCard(item));
            }
        }
    }

    private View makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_FG);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(2), dp(10), dp(2), dp(6));
        return tv;
    }

    private View makeEmptyCard(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextColor(COLOR_SUB);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setPadding(dp(12), dp(14), dp(12), dp(14));
        tv.setBackground(makeBox(COLOR_SOFT_BG, COLOR_MUTED, 1, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View makeBondedCard(final BluetoothDevice device) {
        final String connText = getConnectionLabel(device);
        final boolean connected = "연결됨".equals(connText);
        final boolean busy = "연결 중...".equals(connText) || "해제 중...".equals(connText);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(10), dp(10), dp(10));
        card.setBackground(makeBox(COLOR_BG, COLOR_FG, connected ? 3 : 1, 6));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        infoCol.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (connected || busy) {
                    disconnectDevice(device);
                } else {
                    connectDevice(device);
                }
            }
        });

        TextView nameTv = new TextView(this);
        nameTv.setText(safeDeviceName(device));
        nameTv.setTextColor(COLOR_FG);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(nameTv);

        TextView subTv = new TextView(this);
        subTv.setText(getDeviceTypeLabel(device, false) + " | " + connText);
        subTv.setTextColor(connected ? COLOR_FG : COLOR_SUB);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (connected) {
            subTv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        subTv.setPadding(0, dp(2), 0, 0);
        infoCol.addView(subTv);

        TextView macTv = new TextView(this);
        macTv.setText(device.getAddress());
        macTv.setTextColor(COLOR_MUTED);
        macTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        macTv.setPadding(0, dp(1), 0, 0);
        infoCol.addView(macTv);

        card.addView(infoCol);

        Button connBtn = makeActionButton(connected ? "해제" : "연결", dp(62), dp(36), 13);
        styleButton(connBtn, connected, true);
        LinearLayout.LayoutParams connLp = new LinearLayout.LayoutParams(dp(62), dp(36));
        connLp.leftMargin = dp(6);
        connBtn.setLayoutParams(connLp);
        connBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (connected || busy) {
                    disconnectDevice(device);
                } else {
                    connectDevice(device);
                }
            }
        });
        card.addView(connBtn);

        Button delBtn = makeActionButton("삭제", dp(56), dp(36), 13);
        delBtn.setTextColor(COLOR_SUB);
        delBtn.setBackground(makeBox(COLOR_BG, COLOR_MUTED, 1, 6));
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(dp(56), dp(36));
        delLp.leftMargin = dp(6);
        delBtn.setLayoutParams(delLp);
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmRemoveBond(device);
            }
        });
        card.addView(delBtn);

        return card;
    }

    private View makeFoundCard(final DiscoveredItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(10), dp(10), dp(10));
        card.setBackground(makeBox(COLOR_BG, COLOR_FG, 1, 6));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);

        final boolean bonding = item.device.getBondState() == BluetoothDevice.BOND_BONDING;

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView nameTv = new TextView(this);
        String dispName = !TextUtils.isEmpty(item.name) ? item.name : "이름 없는 기기";
        nameTv.setText(dispName);
        nameTv.setTextColor(COLOR_FG);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(nameTv);

        StringBuilder sb = new StringBuilder();
        sb.append(getDeviceTypeLabel(item.device, item.isBle));
        if (item.rssi != 0) {
            sb.append(" | ").append(item.rssi).append(" dBm");
        }
        if (bonding) {
            sb.append(" | 페어링 중...");
        }
        TextView subTv = new TextView(this);
        subTv.setText(sb.toString());
        subTv.setTextColor(COLOR_SUB);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subTv.setPadding(0, dp(2), 0, 0);
        infoCol.addView(subTv);

        TextView macTv = new TextView(this);
        macTv.setText(item.device.getAddress());
        macTv.setTextColor(COLOR_MUTED);
        macTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        macTv.setPadding(0, dp(1), 0, 0);
        infoCol.addView(macTv);

        card.addView(infoCol);

        Button pairBtn = makeActionButton(bonding ? "진행중" : "페어링", dp(74), dp(36), 13);
        LinearLayout.LayoutParams pairLp = new LinearLayout.LayoutParams(dp(74), dp(36));
        pairLp.leftMargin = dp(8);
        pairBtn.setLayoutParams(pairLp);
        View.OnClickListener pairClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pairDevice(item.device);
            }
        };
        card.setOnClickListener(pairClick);
        pairBtn.setOnClickListener(pairClick);
        card.addView(pairBtn);

        return card;
    }

    private void pairDevice(final BluetoothDevice device) {
        if (device == null) {
            return;
        }
        boolean wasScanning = userRequestedScan || isClassicScanning || isLeScanning;
        if (!wasScanning && adapter != null) {
            try {
                wasScanning = adapter.isDiscovering();
            } catch (Exception ignored) {
            }
        }
        stopAllScans(false);
        updateHeaderAndButtons();
        if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
            connectDevice(device);
            return;
        }
        long delayMs = wasScanning ? 400L : 0L;
        if (wasScanning) {
            showToast("스캔 정리 후 페어링을 시작합니다...");
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || !safeIsEnabled()) {
                    return;
                }
                try {
                    boolean ok = device.createBond();
                    if (ok) {
                        showToast(safeDeviceName(device) + " 페어링을 시작합니다.");
                    } else {
                        showToast("페어링을 시작할 수 없습니다.");
                    }
                } catch (Exception e) {
                    Log.e(TAG, "createBond error", e);
                    showToast("페어링 오류: " + e.getMessage());
                }
                renderLists();
            }
        }, delayMs);
    }

    private void confirmRemoveBond(final BluetoothDevice device) {
        new AlertDialog.Builder(this)
                .setTitle("등록 삭제")
                .setMessage(safeDeviceName(device) + " (" + device.getAddress() + ") 등록을 삭제할까요?")
                .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        removeBond(device);
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void removeBond(BluetoothDevice device) {
        try {
            Method m = BluetoothDevice.class.getMethod("removeBond");
            Object res = m.invoke(device);
            boolean ok = res instanceof Boolean ? ((Boolean) res).booleanValue() : true;
            if (ok) {
                showToast(safeDeviceName(device) + " 등록 삭제됨");
            } else {
                showToast("등록 삭제에 실패했습니다.");
            }
        } catch (Exception e) {
            Log.e(TAG, "removeBond error", e);
            showToast("삭제 오류: " + e.getMessage());
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    renderLists();
                }
            }
        }, 300L);
    }

    private void connectDevice(BluetoothDevice device) {
        if (device == null || adapter == null || !safeIsEnabled()) {
            return;
        }
        bindProfiles();
        stopAllScans(false);

        int major = -1;
        BluetoothClass bc = device.getBluetoothClass();
        if (bc != null) {
            major = bc.getMajorDeviceClass();
        }

        List<BluetoothProfile> targets = new ArrayList<BluetoothProfile>();
        if (major == BluetoothClass.Device.Major.PERIPHERAL) {
            addIfNonNull(targets, inputProxy);
            addIfNonNull(targets, a2dpProxy);
            addIfNonNull(targets, headsetProxy);
        } else if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) {
            addIfNonNull(targets, a2dpProxy);
            addIfNonNull(targets, headsetProxy);
            addIfNonNull(targets, inputProxy);
        } else {
            addIfNonNull(targets, inputProxy);
            addIfNonNull(targets, a2dpProxy);
            addIfNonNull(targets, headsetProxy);
        }

        if (targets.isEmpty()) {
            showToast("프로필 서비스 준비 중입니다. 잠시 후 다시 눌러주세요.");
            return;
        }

        boolean attempted = false;
        for (BluetoothProfile proxy : targets) {
            int st = safeGetConnectionState(proxy, device);
            if (st == BluetoothProfile.STATE_CONNECTED || st == BluetoothProfile.STATE_CONNECTING) {
                attempted = true;
                break;
            }
            if (invokeProfileDeviceMethod(proxy, "connect", device)) {
                attempted = true;
                // 주요 프로파일 연결이 시작되면 AUDIO_VIDEO 외에는 1개만 먼저 시도
                if (major != BluetoothClass.Device.Major.AUDIO_VIDEO || proxy == inputProxy) {
                    break;
                }
            }
        }
        showToast(attempted ? safeDeviceName(device) + " 연결 시도 중..." : "연결할 수 있는 프로필이 없습니다.");
        renderLists();
    }

    private void disconnectDevice(BluetoothDevice device) {
        if (device == null) {
            return;
        }
        boolean disconnected = false;
        BluetoothProfile[] proxies = new BluetoothProfile[]{inputProxy, a2dpProxy, headsetProxy};
        for (BluetoothProfile proxy : proxies) {
            if (proxy == null) {
                continue;
            }
            int st = safeGetConnectionState(proxy, device);
            if (st == BluetoothProfile.STATE_CONNECTED || st == BluetoothProfile.STATE_CONNECTING) {
                if (invokeProfileDeviceMethod(proxy, "disconnect", device)) {
                    disconnected = true;
                }
            }
        }
        if (!disconnected) {
            // 상태를 못 읽었을 때도 우선 해제 시도
            for (BluetoothProfile proxy : proxies) {
                if (proxy != null && invokeProfileDeviceMethod(proxy, "disconnect", device)) {
                    disconnected = true;
                }
            }
        }
        showToast(disconnected ? safeDeviceName(device) + " 연결 해제 요청" : "연결 해제에 실패했습니다.");
        renderLists();
    }

    private void addIfNonNull(List<BluetoothProfile> list, BluetoothProfile proxy) {
        if (proxy != null) {
            list.add(proxy);
        }
    }

    private boolean invokeProfileDeviceMethod(BluetoothProfile proxy, String methodName, BluetoothDevice device) {
        if (proxy == null || device == null) {
            return false;
        }
        try {
            Method m = proxy.getClass().getMethod(methodName, BluetoothDevice.class);
            Object res = m.invoke(proxy, device);
            return !(res instanceof Boolean) || ((Boolean) res).booleanValue();
        } catch (Exception e) {
            Log.w(TAG, methodName + " failed on " + proxy.getClass().getSimpleName() + ": " + e);
            return false;
        }
    }

    private int safeGetConnectionState(BluetoothProfile proxy, BluetoothDevice device) {
        if (proxy == null || device == null) {
            return BluetoothProfile.STATE_DISCONNECTED;
        }
        try {
            return proxy.getConnectionState(device);
        } catch (Exception e) {
            return BluetoothProfile.STATE_DISCONNECTED;
        }
    }

    private boolean isAnyProfileConnectedOrConnecting(BluetoothDevice device) {
        String label = getConnectionLabel(device);
        return "연결됨".equals(label) || "연결 중...".equals(label);
    }

    private String getConnectionLabel(BluetoothDevice device) {
        BluetoothProfile[] proxies = new BluetoothProfile[]{inputProxy, a2dpProxy, headsetProxy};
        boolean connecting = false;
        boolean disconnecting = false;
        for (BluetoothProfile proxy : proxies) {
            int st = safeGetConnectionState(proxy, device);
            if (st == BluetoothProfile.STATE_CONNECTED) {
                return "연결됨";
            } else if (st == BluetoothProfile.STATE_CONNECTING) {
                connecting = true;
            } else if (st == BluetoothProfile.STATE_DISCONNECTING) {
                disconnecting = true;
            }
        }
        if (connecting) {
            return "연결 중...";
        }
        if (disconnecting) {
            return "해제 중...";
        }
        return "연결 안 됨";
    }

    private String getDeviceTypeLabel(BluetoothDevice device, boolean isBleHint) {
        BluetoothClass bc = device.getBluetoothClass();
        if (bc != null) {
            int major = bc.getMajorDeviceClass();
            if (major == BluetoothClass.Device.Major.PERIPHERAL) {
                return "리모컨/입력";
            }
            if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) {
                return "오디오";
            }
            if (major == BluetoothClass.Device.Major.COMPUTER) {
                return "컴퓨터";
            }
            if (major == BluetoothClass.Device.Major.PHONE) {
                return "휴대전화";
            }
        }
        return isBleHint ? "BLE 기기" : "기기";
    }

    private String safeRawName(BluetoothDevice device) {
        try {
            String n = device.getName();
            return n != null ? n.trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private String safeDeviceName(BluetoothDevice device) {
        String n = safeRawName(device);
        return !TextUtils.isEmpty(n) ? n : device.getAddress();
    }

    private void openSystemBluetoothSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            startActivity(intent);
        } catch (Exception e) {
            showToast("기본 블루투스 설정을 열 수 없습니다.");
        }
    }

    private Button makeActionButton(String text, int widthPx, int heightPx, int textSp) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(false);
        btn.setPadding(dp(8), 0, dp(8), 0);
        btn.setMinimumHeight(0);
        btn.setMinimumWidth(0);
        btn.setLayoutParams(new LinearLayout.LayoutParams(widthPx, heightPx));
        styleButton(btn, false, true);
        return btn;
    }

    private void styleButton(Button btn, boolean inverted, boolean enabled) {
        btn.setEnabled(enabled);
        if (!enabled) {
            btn.setBackground(makeBox(COLOR_SOFT_BG, COLOR_MUTED, 1, 6));
            btn.setTextColor(COLOR_MUTED);
        } else if (inverted) {
            btn.setBackground(makeBox(COLOR_FG, COLOR_FG, 2, 6));
            btn.setTextColor(COLOR_BG);
        } else {
            btn.setBackground(makeBox(COLOR_BG, COLOR_FG, 2, 6));
            btn.setTextColor(COLOR_FG);
        }
    }

    private GradientDrawable makeBox(int bgColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(dp(strokeDp), strokeColor);
        return gd;
    }

    private View makeDivider(int heightDp, int color, int topMarginDp, int bottomMarginDp) {
        View v = new View(this);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(heightDp)));
        lp.topMargin = topMarginDp;
        lp.bottomMargin = bottomMarginDp;
        v.setLayoutParams(lp);
        return v;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private int safeGetAdapterState() {
        if (adapter == null) {
            return BluetoothAdapter.STATE_OFF;
        }
        try {
            return adapter.getState();
        } catch (Exception e) {
            return BluetoothAdapter.STATE_OFF;
        }
    }

    private boolean safeIsEnabled() {
        if (adapter == null) {
            return false;
        }
        try {
            return adapter.isEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    private void showToast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
