package com.eli.dime;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.ContactsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Ejecuta las herramientas que el modelo pide. Todo local, sin red. */
final class Tools {
    private Tools() {}

    /** Lo pone MainActivity: muestra el diálogo de Android para conceder un permiso. */
    interface Asker {
        void ask(String permission);
    }

    static volatile Asker asker;

    static void ask(String permission) {
        Asker a = asker;
        if (a != null) a.ask(permission);
    }

    /** Herramientas que se ofrecen al modelo local (pequeño): con las ~30 completas se confunde. */
    private static final java.util.Set<String> CORE = new java.util.HashSet<>(java.util.Arrays.asList(
            "abrir_app", "llamar", "leer_notificaciones", "crear_temporizador", "buscar_web", "estado_telefono",
            "crear_alarma", "linterna", "volumen", "enviar_whatsapp", "reproducir_musica", "clima"));

    static JSONArray schemaCore() throws Exception {
        JSONArray all = schema(), out = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            if (CORE.contains(all.getJSONObject(i).getString("name"))) out.put(all.getJSONObject(i));
        }
        return out;
    }

    /** null si hay permiso de contactos; si no, lo pide y devuelve el texto para el modelo. */
    static String sinPermisoContactos(Context c) {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) return null;
        ask(Manifest.permission.READ_CONTACTS);
        return "Falta el permiso de contactos. Acabo de mostrarle al usuario el diálogo para concederlo: "
                + "pídele que lo acepte y que repita la petición. No preguntes por el nombre del contacto.";
    }

    /** Definición de herramientas para el cuerpo de la petición. */
    static JSONArray schema() throws Exception {
        JSONArray t = new JSONArray();
        t.put(tool("abrir_app",
                "Abre una aplicación instalada por su nombre aproximado. Úsala cuando el usuario quiera entrar a una app.",
                prop("nombre", "Nombre de la app, como lo diría el usuario (ej. 'whatsapp', 'ajustes', 'cámara')."),
                "nombre"));
        t.put(tool("buscar_apps",
                "Lista las apps instaladas que coinciden con un texto. Úsala cuando no estés seguro de cuál app abrir o el usuario pregunta qué tiene.",
                prop("texto", "Texto a buscar entre los nombres de las apps."),
                "texto"));
        t.put(tool("llamar",
                "Abre el marcador con un número o un contacto listo para llamar. No marca solo; el usuario pulsa llamar.",
                prop("a", "Nombre de contacto o número de teléfono."),
                "a"));
        t.put(tool("leer_notificaciones",
                "Devuelve las notificaciones visibles en la barra de estado. Úsala cuando el usuario pregunte qué le llegó o qué hay de nuevo.",
                null, null));
        t.put(tool("crear_temporizador",
                "Crea un temporizador en el reloj del sistema.",
                dualProp("segundos", "Duración total en segundos.",
                        "etiqueta", "Texto breve para el temporizador (opcional)."),
                "segundos"));
        t.put(tool("buscar_web",
                "Abre el navegador con una búsqueda o una URL. Úsala para información que no está en el teléfono.",
                prop("consulta", "Términos de búsqueda, o una URL completa."),
                "consulta"));
        MoreTools.addSchema(t);
        return t;
    }

    /** Ejecuta la herramienta y devuelve un texto de resultado para el modelo. */
    static String run(Context c, String name, JSONObject in) {
        try {
            switch (name) {
                case "abrir_app": return abrirApp(c, in.optString("nombre", ""));
                case "buscar_apps": return buscarApps(in.optString("texto", ""));
                case "llamar": return llamar(c, in.optString("a", ""));
                case "leer_notificaciones": return leerNotifs(c);
                case "crear_temporizador": return temporizador(c, in.optInt("segundos", 0), in.optString("etiqueta", ""));
                case "buscar_web": return buscarWeb(c, in.optString("consulta", ""));
                default:
                    String out = MoreTools.run(c, name, in);
                    return out != null ? out : "Herramienta desconocida: " + name;
            }
        } catch (Exception e) {
            return "Error ejecutando " + name + ": " + e.getMessage();
        }
    }

    private static String abrirApp(Context c, String nombre) {
        Apps.refreshIfStale(c);
        List<Apps.App> found = Apps.search(nombre, 6);
        if (found.isEmpty()) return "No encontré ninguna app parecida a \"" + nombre + "\".";
        Apps.App best = Apps.best(found);
        if (best == null) {
            StringBuilder sb = new StringBuilder("Hay varias parecidas, ¿cuál? ");
            for (int i = 0; i < found.size(); i++) sb.append(i > 0 ? ", " : "").append(found.get(i).label);
            return sb.toString();
        }
        return Apps.launch(c, best) ? "Abriendo " + best.label + "." : "No pude abrir " + best.label + ".";
    }

    private static String buscarApps(String texto) {
        List<Apps.App> found = Apps.search(texto, 12);
        if (found.isEmpty()) return "Sin coincidencias para \"" + texto + "\".";
        StringBuilder sb = new StringBuilder("Apps: ");
        for (int i = 0; i < found.size(); i++) sb.append(i > 0 ? ", " : "").append(found.get(i).label);
        return sb.toString();
    }

    private static String llamar(Context c, String a) {
        String numero = a.trim();
        String etiqueta = numero;
        boolean esNumero = numero.matches("[+()\\-\\s0-9]{4,}");
        if (!esNumero) {
            String falta = sinPermisoContactos(c);
            if (falta != null) return falta;
            String[] hit = buscarContacto(c, numero);
            if (hit == null) return "No hay ningún contacto que coincida con \"" + a + "\" (el permiso de contactos sí está concedido).";
            etiqueta = hit[0];
            numero = hit[1];
        }
        try {
            Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + numero.replaceAll("\\s", "")));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "Marcador abierto con " + etiqueta + ". El usuario confirma la llamada.";
        } catch (Exception e) {
            return "No pude abrir el marcador: " + e.getMessage();
        }
    }

    /** Devuelve {nombre, numero} o null. */
    static String[] buscarContacto(Context c, String nombre) {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return null;
        Uri uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(nombre));
        String[] cols = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER};
        try (Cursor cur = c.getContentResolver().query(uri, cols, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                return new String[]{cur.getString(0), cur.getString(1)};
            }
        } catch (Exception ignored) {
        }
        // Segundo intento tolerante: sin tildes ni mayúsculas, y el nombre en cualquier posición
        // ("mama" encuentra "Mi Mamá ❤").
        String q = Apps.norm(nombre);
        if (q.isEmpty()) return null;
        try (Cursor cur = c.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols, null, null, null)) {
            String[] best = null;
            while (cur != null && cur.moveToNext()) {
                String n = Apps.norm(cur.getString(0));
                if (n.equals(q)) return new String[]{cur.getString(0), cur.getString(1)};
                if (best == null && (n.contains(q) || (n.length() >= 3 && q.contains(n)))) {
                    best = new String[]{cur.getString(0), cur.getString(1)};
                }
            }
            return best;
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String leerNotifs(Context c) {
        if (!NotifListener.enabled(c))
            return "Aún no tengo permiso de notificaciones. El usuario puede concederlo desde los ajustes de Dime.";
        JSONArray snap = NotifListener.snapshot();
        if (snap == null) return "El lector de notificaciones no está activo todavía. Pídele al usuario que lo reactive en ajustes.";
        if (snap.length() == 0) return "No hay notificaciones nuevas.";
        return "Notificaciones actuales (JSON): " + snap.toString();
    }

    private static String temporizador(Context c, int segundos, String etiqueta) {
        if (segundos <= 0) return "Dime cuántos segundos o minutos.";
        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, segundos)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!etiqueta.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta);
        try {
            c.startActivity(i);
            return "Temporizador de " + segundos + " s creado.";
        } catch (Exception e) {
            return "No hay app de reloj que acepte temporizadores.";
        }
    }

    private static String buscarWeb(Context c, String consulta) {
        String q = consulta.trim();
        Uri uri = (q.startsWith("http://") || q.startsWith("https://"))
                ? Uri.parse(q)
                : Uri.parse("https://www.google.com/search?q=" + Uri.encode(q));
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "Abrí el navegador con: " + q;
        } catch (Exception e) {
            return "No hay navegador disponible.";
        }
    }

    // --- helpers para construir el esquema ---

    private static JSONObject tool(String name, String desc, JSONObject props, String required) throws Exception {
        JSONObject schema = new JSONObject().put("type", "object");
        schema.put("properties", props == null ? new JSONObject() : props);
        JSONArray req = new JSONArray();
        if (required != null) req.put(required);
        schema.put("required", req);
        schema.put("additionalProperties", false);
        return new JSONObject().put("name", name).put("description", desc).put("input_schema", schema);
    }

    private static JSONObject prop(String name, String desc) throws Exception {
        return new JSONObject().put(name, new JSONObject().put("type", "string").put("description", desc));
    }

    private static JSONObject dualProp(String n1, String d1, String n2, String d2) throws Exception {
        JSONObject p = new JSONObject();
        p.put(n1, new JSONObject().put("type", "integer").put("description", d1));
        p.put(n2, new JSONObject().put("type", "string").put("description", d2));
        return p;
    }
}
