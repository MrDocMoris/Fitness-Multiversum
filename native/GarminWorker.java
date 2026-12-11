package de.mrdocmoris.fitness;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Holt im Hintergrund (auch nachts, App geschlossen) die Garmin-Daten über die offizielle Personal API.
 *  Welche Adressen abgefragt werden, gibt die App vor (FitBridge.setGarmin); ausgewertet wird beim nächsten Öffnen. */
public class GarminWorker extends Worker {
    static final String BASE = "https://personal.connectapi.garmin.com";
    static final String TOKEN = "/personalapitoken-service/personal-api/personal-api-key/token";

    public GarminWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    private static String day(int offset) {
        Calendar c = Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR, offset);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(c.getTime());
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private static HttpURLConnection open(String url, String method, String auth) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method); c.setConnectTimeout(20000); c.setReadTimeout(30000);
        c.setRequestProperty("Authorization", auth); c.setRequestProperty("Accept", "application/json");
        return c;
    }

    @NonNull @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        SharedPreferences sp = ctx.getSharedPreferences("fitm_garmin", Context.MODE_PRIVATE);
        String key = sp.getString("key", "");
        if (key.isEmpty() || !sp.getBoolean("enabled", false)) return Result.success();
        try {
            // Zugangs-Token holen (24 h gültig, ohne Refresh – einfach jedes Mal neu)
            HttpURLConnection tc = open(BASE + TOKEN, "POST", "ApiKey " + key.trim());
            tc.setDoOutput(true); OutputStream os = tc.getOutputStream(); os.close();
            int code = tc.getResponseCode();
            if (code == 401 || code == 403) { sp.edit().putString("err", "Garmin lehnt den Schlüssel ab – evtl. abgelaufen.").apply(); return Result.success(); }
            if (code >= 300) return Result.retry();
            String tok = readAll(tc.getInputStream()).trim();
            if (tok.startsWith("{")) { JSONObject j = new JSONObject(tok); tok = j.optString("access_token", j.optString("accessToken", j.optString("token", ""))); }
            tok = tok.replaceAll("^\"|\"$", "");
            if (tok.isEmpty()) return Result.retry();

            JSONArray jobs = new JSONArray(sp.getString("jobs", "[]"));
            JSONObject res = new JSONObject();
            int ok = 0;
            for (int i = 0; i < jobs.length(); i++) {
                JSONObject job = jobs.getJSONObject(i);
                String path = job.getString("p")
                        .replace("{T}", day(0)).replace("{A}", day(-2)).replace("{A7}", day(-7)).replace("{A30}", day(-30));
                try {
                    HttpURLConnection c = open(BASE + path, "GET", "Bearer " + tok);
                    int rc = c.getResponseCode();
                    if (rc == 200) { res.put(job.getString("k"), readAll(c.getInputStream())); ok++; }
                    else if (rc == 204) { res.put(job.getString("k"), ""); ok++; }
                } catch (Exception ignored) { }
            }
            if (ok == 0) return Result.retry();
            JSONObject out = new JSONObject();
            out.put("ts", System.currentTimeMillis()); out.put("res", res);
            sp.edit().putString("bg", out.toString()).putString("err", "").apply();
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }
}
