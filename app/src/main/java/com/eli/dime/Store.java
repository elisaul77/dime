package com.eli.dime;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Preferencias y archivos privados de la app. */
final class Store {
    static final String DEFAULT_MODEL = "claude-haiku-5-5";
    static final String[] MODELS = {
            "claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5", "claude-fable-5-2"
    };

    private Store() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("dime", Context.MODE_PRIVATE);
    }

    static String key(Context c) {
        return prefs(c).getString("api_key", "").trim();
    }

    static String model(Context c) {
        return prefs(c).getString("model", DEFAULT_MODEL);
    }

    static SharedPreferences usage(Context c) {
        return c.getSharedPreferences("dime_usage", Context.MODE_PRIVATE);
    }

    /** Cuenta un uso de la app para ordenar las sugerencias. */
    static void bump(Context c, String pkg) {
        SharedPreferences u = usage(c);
        u.edit().putInt(pkg, u.getInt(pkg, 0) + 1).apply();
    }

    /** true = cerebro local (modelo en el teléfono); false = API en la nube. */
    static boolean local(Context c) {
        return "local".equals(prefs(c).getString("engine", "cloud"));
    }

    static boolean directCall(Context c) {
        return prefs(c).getBoolean("direct_call", false);
    }

    static JSONArray loadArray(Context c, String name) {
        File f = new File(c.getFilesDir(), name);
        if (!f.exists()) return new JSONArray();
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new JSONArray(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static void saveArray(Context c, String name, JSONArray arr) {
        File tmp = new File(c.getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(new File(c.getFilesDir(), name));
    }
}
