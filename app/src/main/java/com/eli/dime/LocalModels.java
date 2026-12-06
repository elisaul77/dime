package com.eli.dime;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Archivos de modelos .litertlm de Dime: catálogo, descarga (DownloadManager) e importación. */
final class LocalModels {
    /** {nombre visible, archivo, URL, tamaño}. */
    static final String[][] CATALOG = {
            {"Gemma 4 E2B", "gemma-4-E2B-it.litertlm",
                    "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
                    "2,6 GB"},
            {"Qwen3 0.6B", "Qwen3-0.6B.litertlm",
                    "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
                    "0,6 GB"},
    };
    private static final long MIN_BYTES = 50L * 1024 * 1024;

    /** Texto de avance de una importación en curso, o null. */
    static volatile String importing;

    private LocalModels() {}

    static File dir(Context c) {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        File d = new File(base, "models");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static String downloadingFile(Context c) {
        SharedPreferences p = Store.prefs(c);
        return p.getLong("dl_id", -1) < 0 ? "" : p.getString("dl_file", "");
    }

    /** Modelos completos en disco (excluye el que aún se está descargando o importando). */
    static List<File> ready(Context c) {
        List<File> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs == null) return out;
        String busy = downloadingFile(c);
        for (File f : fs) {
            if (!f.getName().endsWith(".litertlm") || f.length() < MIN_BYTES) continue;
            if (f.getName().equals(busy)) continue;
            out.add(f);
        }
        return out;
    }

    /** El modelo a usar: el elegido en ajustes o, si falta, el primero disponible. */
    static File active(Context c) {
        List<File> r = ready(c);
        if (r.isEmpty()) return null;
        String want = Store.prefs(c).getString("local_model", "");
        for (File f : r) if (f.getName().equals(want)) return f;
        return r.get(0);
    }

    static void use(Context c, String file) {
        Store.prefs(c).edit().putString("local_model", file).apply();
    }

    static String label(String file) {
        for (String[] m : CATALOG) if (m[1].equals(file)) return m[0];
        return file.replace(".litertlm", "");
    }

    static String startDownload(Context c, int idx) {
        if (c.getExternalFilesDir(null) == null) return "No hay almacenamiento disponible para la descarga.";
        if (!downloadingFile(c).isEmpty()) return "Ya hay una descarga en curso.";
        String[] m = CATALOG[idx];
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), m[1]).delete();
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(m[2]))
                    .setTitle("Dime: " + m[0])
                    .setDescription("Modelo local (" + m[3] + ")")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setAllowedOverMetered(false) // son gigas: solo por wifi
                    .setDestinationInExternalFilesDir(c, null, "models/" + m[1]);
            long id = dm.enqueue(r);
            Store.prefs(c).edit().putLong("dl_id", id).putString("dl_file", m[1]).apply();
            return null;
        } catch (Exception e) {
            return "No pude iniciar la descarga: " + e.getMessage();
        }
    }

    static void cancelDownload(Context c) {
        SharedPreferences p = Store.prefs(c);
        long id = p.getLong("dl_id", -1);
        if (id < 0) return;
        try {
            ((DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE)).remove(id);
        } catch (Exception ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), p.getString("dl_file", "x")).delete();
        p.edit().remove("dl_id").remove("dl_file").apply();
    }

    /** Estado legible de la descarga en curso; null si no hay ninguna. Cierra la descarga al terminar. */
    static String pollDownload(Context c) {
        SharedPreferences p = Store.prefs(c);
        long id = p.getLong("dl_id", -1);
        if (id < 0) return null;
        String file = p.getString("dl_file", "");
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (cur == null || !cur.moveToFirst()) {
                p.edit().remove("dl_id").remove("dl_file").apply();
                return null;
            }
            int st = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            long done = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            int reason = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
            String name = label(file);
            if (st == DownloadManager.STATUS_SUCCESSFUL) {
                SharedPreferences.Editor e = p.edit().remove("dl_id").remove("dl_file");
                if (p.getString("local_model", "").isEmpty()) e.putString("local_model", file);
                e.apply();
                return null;
            }
            if (st == DownloadManager.STATUS_FAILED) {
                cancelDownload(c);
                return "La descarga de " + name + " falló (código " + reason + "). Inténtalo de nuevo.";
            }
            String pct = total > 0 ? (done * 100 / total) + " % de " + gb(total) : gb(done);
            if (st == DownloadManager.STATUS_PAUSED) {
                return "Descarga de " + name + " en pausa (" + pct + ")"
                        + (reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI ? ": esperando wifi." : ": esperando red.");
            }
            return "Descargando " + name + ": " + pct;
        } catch (Exception e) {
            return "No pude consultar la descarga.";
        }
    }

    /** Copia a Dime un .litertlm elegido por el usuario. Bloquea: llamar fuera del hilo principal. */
    static String importFile(Context c, Uri uri) {
        String name = "importado.litertlm";
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && cur.getString(0) != null) name = cur.getString(0);
        } catch (Exception ignored) {
        }
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!name.endsWith(".litertlm")) return "Ese archivo no es un modelo .litertlm.";
        File dst = new File(dir(c), name), tmp = new File(dir(c), name + ".tmp");
        importing = "Importando " + name + "…";
        try (InputStream in = c.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) return "No pude abrir el archivo.";
            byte[] buf = new byte[1 << 20];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                importing = "Importando " + name + ": " + gb(done);
            }
            out.flush();
            if (done < MIN_BYTES) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return "El archivo es demasiado pequeño para ser un modelo.";
            }
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
            if (!tmp.renameTo(dst)) return "No pude guardar el modelo.";
            use(c, name);
            return null;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return "Falló la importación: " + e.getMessage();
        } finally {
            importing = null;
        }
    }

    static String gb(long bytes) {
        return bytes >= (1L << 30)
                ? String.format(Locale.US, "%.1f GB", bytes / (double) (1L << 30))
                : (bytes >> 20) + " MB";
    }
}
