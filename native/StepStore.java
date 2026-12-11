package de.mrdocmoris.fitness;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Schritte über den Schrittzähler-Sensor des Handys. Der Sensor zählt seit dem letzten Neustart;
 *  wir merken uns den letzten Wert und schreiben die Differenz dem aktuellen Tag gut. */
public class StepStore {
    static final String PREFS = "fitm_steps";

    static boolean available(Context ctx) {
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null;
    }

    /** Liest den aktuellen Zählerstand (wartet höchstens timeoutMs). -1 = nicht verfügbar. */
    static long read(Context ctx, long timeoutMs) {
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return -1;
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if (s == null) return -1;
        final long[] v = {-1};
        final CountDownLatch latch = new CountDownLatch(1);
        HandlerThread ht = new HandlerThread("fitm-steps");
        ht.start();
        SensorEventListener l = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) { v[0] = (long) e.values[0]; latch.countDown(); }
            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        try {
            sm.registerListener(l, s, SensorManager.SENSOR_DELAY_FASTEST, new Handler(ht.getLooper()));
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try { sm.unregisterListener(l); } catch (Exception ignored) {}
            ht.quitSafely();
        }
        return v[0];
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(new Date()); }

    /** Neuen Zählerstand verbuchen. */
    static synchronized void sample(Context ctx, long counter) {
        if (counter < 0) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = sp.getLong("last", -1);
        long delta = last < 0 ? 0 : (counter >= last ? counter - last : counter); // kleiner = Neustart
        if (delta > 60000) delta = 0; // unplausibel, verwerfen
        try {
            JSONObject days = new JSONObject(sp.getString("days", "{}"));
            String t = today();
            days.put(t, days.optLong(t, 0) + delta);
            // nur die letzten 120 Tage behalten
            Calendar c = Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR, -120);
            String cut = new SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(c.getTime());
            ArrayList<String> keys = new ArrayList<>();
            for (Iterator<String> it = days.keys(); it.hasNext(); ) keys.add(it.next());
            Collections.sort(keys);
            for (String k : keys) if (k.compareTo(cut) < 0) days.remove(k);
            sp.edit().putLong("last", counter).putString("days", days.toString()).putLong("ts", System.currentTimeMillis()).apply();
        } catch (Exception ignored) {}
    }

    static String days(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("days", "{}"); }
}
