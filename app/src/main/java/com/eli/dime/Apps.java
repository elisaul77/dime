package com.eli.dime;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Locale;

/** Índice de apps instaladas con búsqueda tolerante por nombre. */
final class Apps {
    static final class App {
        String label, norm, pkg, cls;
        int score;
    }

    private static volatile List<App> cache = new ArrayList<>();
    private static volatile long loadedAt;

    private Apps() {}

    static void refreshIfStale(Context c) {
        if (System.currentTimeMillis() - loadedAt < 60_000 && !cache.isEmpty()) return;
        refresh(c);
    }

    static synchronized void refresh(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> out = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
            if (ri.activityInfo == null) continue;
            if (c.getPackageName().equals(ri.activityInfo.packageName)) continue;
            App a = new App();
            CharSequence l = ri.loadLabel(pm);
            a.label = l == null ? ri.activityInfo.packageName : l.toString();
            a.norm = norm(a.label);
            a.pkg = ri.activityInfo.packageName;
            a.cls = ri.activityInfo.name;
            out.add(a);
        }
        Collections.sort(out, (x, y) -> x.norm.compareTo(y.norm));
        cache = out;
        loadedAt = System.currentTimeMillis();
    }

    static List<App> all() {
        return cache;
    }

    /** Minúsculas, sin tildes ni signos, espacios colapsados. */
    static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9ñ+ ]+", " ").replaceAll("\\s+", " ").trim();
    }

    private static int score(String q, App a) {
        String n = a.norm;
        if (n.equals(q)) return 100;
        if (n.startsWith(q)) return 85;
        for (String w : n.split(" ")) if (w.startsWith(q)) return 75;
        if (n.contains(q)) return 60;
        if (n.length() >= 4 && q.contains(n)) return 55;
        if (q.length() >= 4 && lev(q, n) <= (q.length() >= 7 ? 2 : 1)) return 50;
        if (q.length() >= 4 && a.pkg.toLowerCase(Locale.ROOT).contains(q.replace(" ", ""))) return 40;
        return 0;
    }

    /** Coincidencias ordenadas de mejor a peor. */
    static List<App> search(String query, int max) {
        String q = norm(query);
        List<App> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        for (App a : cache) {
            int s = score(q, a);
            if (s > 0) {
                a.score = s;
                out.add(a);
            }
        }
        Collections.sort(out, (x, y) -> y.score != x.score ? y.score - x.score : x.norm.length() - y.norm.length());
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** La app a abrir si la búsqueda es inequívoca; null si no hay o es ambigua. */
    static App best(List<App> found) {
        if (found.isEmpty()) return null;
        App top = found.get(0);
        if (found.size() == 1 || top.score == 100) return top;
        return top.score - found.get(1).score >= 10 ? top : null;
    }

    static boolean launch(Context c, App a) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(new ComponentName(a.pkg, a.cls));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
            Store.bump(c, a.pkg);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static final ConcurrentHashMap<String, Drawable> ICONS = new ConcurrentHashMap<>();

    static Drawable icon(Context c, App a) {
        String k = a.pkg + "/" + a.cls;
        Drawable d = ICONS.get(k);
        if (d != null) return d;
        PackageManager pm = c.getPackageManager();
        try {
            d = pm.getActivityIcon(new ComponentName(a.pkg, a.cls));
        } catch (Exception e) {
            d = pm.getDefaultActivityIcon();
        }
        ICONS.put(k, d);
        return d;
    }

    /** Las apps más usadas desde Dime; se completa con teléfono, mensajes, cámara y navegador. */
    static List<App> top(Context c, int max) {
        final SharedPreferences u = Store.usage(c);
        List<App> snap = cache;
        List<App> out = new ArrayList<>();
        for (App a : snap) if (u.getInt(a.pkg, 0) > 0) out.add(a);
        Collections.sort(out, (x, y) -> u.getInt(y.pkg, 0) - u.getInt(x.pkg, 0));
        if (out.size() > max) return new ArrayList<>(out.subList(0, max));
        Intent[] defaults = {
                new Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
                new Intent("android.media.action.STILL_IMAGE_CAMERA"),
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        };
        PackageManager pm = c.getPackageManager();
        for (Intent i : defaults) {
            if (out.size() >= max) break;
            try {
                ResolveInfo ri = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                boolean dup = false;
                for (App a : out) if (a.pkg.equals(pkg)) dup = true;
                if (dup) continue;
                for (App a : snap) {
                    if (a.pkg.equals(pkg)) {
                        out.add(a);
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
