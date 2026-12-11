package de.mrdocmoris.fitness;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.speech.RecognizerIntent;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.PermissionState;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import java.util.ArrayList;

/** Brücke für Widget, Spracheingabe, Handy-Schrittzähler und Garmin-Abgleich im Hintergrund. */
@CapacitorPlugin(name = "FitBridge", permissions = {
    @Permission(strings = {Manifest.permission.ACTIVITY_RECOGNITION}, alias = "activity")
})
public class FitBridgePlugin extends Plugin {
    private SharedPreferences prefs() { return getContext().getSharedPreferences("fitm", Context.MODE_PRIVATE); }

    @PluginMethod
    public void setWidget(PluginCall call) {
        SharedPreferences.Editor e = prefs().edit();
        for (String k : new String[]{"date", "value", "label", "sub", "water", "goal", "wgoal"}) e.putString("w_" + k, call.getString(k, ""));
        e.apply();
        FitWidget.updateAll(getContext());
        call.resolve();
    }

    @PluginMethod
    public void listen(PluginCall call) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, call.getString("lang", "de-DE"));
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, call.getString("prompt", "Was hast du gegessen?"));
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        try { startActivityForResult(call, i, "speechResult"); }
        catch (Exception e) { call.reject("Spracherkennung nicht verfügbar"); }
    }

    @ActivityCallback
    private void speechResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        JSObject r = new JSObject();
        ArrayList<String> m = (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) ? result.getData().getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
        r.put("text", m != null && !m.isEmpty() ? m.get(0) : "");
        JSArray a = new JSArray(); if (m != null) for (String s : m) a.put(s);
        r.put("all", a);
        call.resolve(r);
    }

    /* ---------- Schrittzähler (Handy-Sensor) ---------- */
    private boolean actGranted() { return Build.VERSION.SDK_INT < 29 || getPermissionState("activity") == PermissionState.GRANTED; }

    private void scheduleSteps(boolean on) {
        WorkManager wm = WorkManager.getInstance(getContext());
        if (!on) { wm.cancelUniqueWork("fitm-steps"); return; }
        PeriodicWorkRequest r = new PeriodicWorkRequest.Builder(StepWorker.class, 15, TimeUnit.MINUTES).build();
        wm.enqueueUniquePeriodicWork("fitm-steps", ExistingPeriodicWorkPolicy.KEEP, r);
    }

    @PluginMethod
    public void stepsStatus(PluginCall call) {
        JSObject r = new JSObject();
        r.put("available", StepStore.available(getContext()));
        r.put("granted", actGranted());
        call.resolve(r);
    }

    @PluginMethod
    public void stepsEnable(PluginCall call) {
        if (!StepStore.available(getContext())) { call.reject("Dieses Handy hat keinen Schrittzähler-Sensor"); return; }
        if (actGranted()) { startSteps(call); return; }
        requestPermissionForAlias("activity", call, "actPermResult");
    }

    @PermissionCallback
    private void actPermResult(PluginCall call) {
        if (actGranted()) startSteps(call); else call.reject("Ohne die Berechtigung „Körperliche Aktivität“ kann die App keine Schritte zählen");
    }

    private void startSteps(PluginCall call) {
        scheduleSteps(true);
        long c = StepStore.read(getContext(), 3000);
        if (c >= 0) StepStore.sample(getContext(), c);
        JSObject r = new JSObject(); r.put("granted", true); call.resolve(r);
    }

    @PluginMethod
    public void stepsDisable(PluginCall call) { scheduleSteps(false); call.resolve(); }

    @PluginMethod
    public void stepsGet(PluginCall call) {
        JSObject r = new JSObject();
        if (actGranted() && StepStore.available(getContext())) {
            scheduleSteps(true);
            long c = StepStore.read(getContext(), 3000);
            if (c >= 0) StepStore.sample(getContext(), c);
        }
        try { r.put("days", new JSObject(StepStore.days(getContext()))); } catch (Exception e) { r.put("days", new JSObject()); }
        r.put("granted", actGranted());
        call.resolve(r);
    }

    /* ---------- Garmin im Hintergrund ---------- */
    @PluginMethod
    public void setGarmin(PluginCall call) {
        SharedPreferences sp = getContext().getSharedPreferences("fitm_garmin", Context.MODE_PRIVATE);
        boolean on = call.getBoolean("enabled", false) && !call.getString("key", "").isEmpty();
        JSArray jobs = call.getArray("jobs", new JSArray());
        sp.edit().putString("key", call.getString("key", "")).putBoolean("enabled", on).putString("jobs", jobs.toString()).apply();
        WorkManager wm = WorkManager.getInstance(getContext());
        if (!on) { wm.cancelUniqueWork("fitm-garmin"); call.resolve(); return; }
        Constraints net = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        int hours = call.getInt("hours", 3);
        PeriodicWorkRequest r = new PeriodicWorkRequest.Builder(GarminWorker.class, hours, TimeUnit.HOURS).setConstraints(net).build();
        wm.enqueueUniquePeriodicWork("fitm-garmin", ExistingPeriodicWorkPolicy.UPDATE, r);
        call.resolve();
    }

    @PluginMethod
    public void garminRunNow(PluginCall call) {
        Constraints net = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager.getInstance(getContext()).enqueueUniqueWork("fitm-garmin-now", ExistingWorkPolicy.REPLACE, new OneTimeWorkRequest.Builder(GarminWorker.class).setConstraints(net).build());
        call.resolve();
    }

    @PluginMethod
    public void getGarminBg(PluginCall call) {
        SharedPreferences sp = getContext().getSharedPreferences("fitm_garmin", Context.MODE_PRIVATE);
        JSObject r = new JSObject();
        try { r.put("data", new JSObject(sp.getString("bg", "{}"))); } catch (Exception e) { r.put("data", new JSObject()); }
        r.put("err", sp.getString("err", ""));
        call.resolve(r);
    }
}
