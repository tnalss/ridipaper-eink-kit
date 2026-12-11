package com.reoitapp.appcleaner;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String TAG = "AppCleaner";

    private static final Set<String> PROTECTED = new HashSet<String>(Arrays.asList(
        "com.reoitapp.appcleaner",
        "com.reoitapp.inkremote",
        "com.reoitapp.inkclock",
        "com.reoitapp.inkbt",
        "cn.modificator.launchr3",
        "cn.modificator.launcher",
        "kor.superuser.config",
        "de.robv.android.xposed.installer",
        "com.spazedog.xposed.additionsgb",
        "win.limerainne.ridiposed",
        "com.mrbimc.udn.lite",
        "com.milliekitkat.enabler",
        "com.devadvance.rootcloak2",
        "com.thermatk.android.xf.fakegapps",
        "com.lcis.seeder",
        "com.oasisfeng.greenify",
        "ui.robot.rotate",
        "com.google.android.gms",
        "com.android.vending"
    ));

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Thread(new Runnable() {
            @Override
            public void run() {
                cleanApps();
            }
        }).start();
    }

    private void cleanApps() {
        int killed = 0;
        long availMb = 0L;
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            PackageManager pm = getPackageManager();
            Set<String> targets = new LinkedHashSet<String>();

            List<ActivityManager.RunningAppProcessInfo> procs = am != null ? am.getRunningAppProcesses() : null;
            if (procs != null) {
                for (ActivityManager.RunningAppProcessInfo p : procs) {
                    if (p.pkgList == null) continue;
                    for (String pkg : p.pkgList) {
                        if (pkg == null || pkg.length() == 0 || PROTECTED.contains(pkg)) continue;
                        if (!pkg.matches("[a-zA-Z0-9._]+")) continue;
                        try {
                            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                            targets.add(pkg);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }

            if (!targets.isEmpty() && am != null) {
                StringBuilder cmd = new StringBuilder();
                for (String pkg : targets) {
                    try {
                        am.killBackgroundProcesses(pkg);
                    } catch (Throwable ignored) {
                    }
                    if (cmd.length() > 0) cmd.append("; ");
                    cmd.append("am force-stop ").append(pkg);
                }
                try {
                    Process proc = Runtime.getRuntime().exec(new String[] { "su", "-c", cmd.toString() });
                    int rc = proc.waitFor();
                    Log.i(TAG, "force-stop targets=" + targets + " rc=" + rc);
                } catch (Throwable t) {
                    Log.e(TAG, "su force-stop failed", t);
                }
                killed = targets.size();
                try {
                    Thread.sleep(150L);
                } catch (Throwable ignored) {
                }
            }

            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                availMb = mi.availMem / (1024L * 1024L);
            }
        } catch (Throwable t) {
            Log.e(TAG, "cleanApps error", t);
        }

        final String msg = (killed > 0)
            ? (killed + "개 앱 종료 · 여유 RAM " + availMb + " MB")
            : ("정리할 앱 없음 · 여유 RAM " + availMb + " MB");

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
                finish();
                overridePendingTransition(0, 0);
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }
                }, 250L);
            }
        });
    }
}
