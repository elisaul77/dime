package com.eli.dime;

import android.Manifest;
import android.app.SearchManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Segunda tanda de herramientas: lo que convierte a Dime en asistente (mensajes, alarmas, agenda,
 * multimedia, controles del teléfono, clima, Wikipedia y memoria). Todas usan APIs normales de
 * Android. Las que envían algo a otra persona dejan el mensaje escrito y el usuario pulsa enviar.
 */
final class MoreTools {
    static final String MEMORY_FILE = "memory.json";

    private MoreTools() {}

    // ------------------------------------------------------------------ esquema

    static void addSchema(JSONArray t) throws Exception {
        t.put(def("estado_telefono",
                "Devuelve fecha y hora exactas, batería, tipo de conexión y volumen. Úsala para '¿qué hora es?', '¿cuánta batería tengo?' y similares.",
                null));
        t.put(def("crear_alarma",
                "Programa una alarma en el reloj del sistema a una hora del día (formato 24 h). Sirve también como recordatorio a una hora concreta usando la etiqueta.",
                "hora,minutos",
                "hora", "integer", "Hora de 0 a 23.",
                "minutos", "integer", "Minutos de 0 a 59.",
                "etiqueta", "string", "Texto de la alarma (opcional)."));
        t.put(def("linterna", "Enciende o apaga la linterna del teléfono.", "encender",
                "encender", "boolean", "true para encender, false para apagar."));
        t.put(def("volumen", "Ajusta el volumen del teléfono.", "porcentaje",
                "porcentaje", "integer", "Nivel de 0 a 100.",
                "canal", "string", "multimedia (por defecto), timbre o alarma."));
        t.put(def("control_multimedia", "Controla la música o el video que está sonando.", "accion",
                "accion", "string", "Una de: reproducir, pausar, siguiente, anterior."));
        t.put(def("reproducir_musica",
                "Pide a la app de música del teléfono que reproduzca una canción, artista, álbum o género.", "consulta",
                "consulta", "string", "Qué reproducir, p. ej. 'Carlos Vives' o 'música para concentrarse'."));
        t.put(def("enviar_whatsapp",
                "Abre WhatsApp en el chat de un contacto con el mensaje ya escrito. El usuario revisa y pulsa enviar.", "a,mensaje",
                "a", "string", "Nombre del contacto o número de teléfono.",
                "mensaje", "string", "Texto del mensaje."));
        t.put(def("enviar_sms",
                "Abre la app de mensajes con un SMS ya escrito para un contacto. El usuario pulsa enviar.", "a,mensaje",
                "a", "string", "Nombre del contacto o número de teléfono.",
                "mensaje", "string", "Texto del mensaje."));
        t.put(def("enviar_correo", "Abre la app de correo con un borrador listo. El usuario pulsa enviar.", "asunto,cuerpo",
                "para", "string", "Dirección de correo del destinatario (opcional).",
                "asunto", "string", "Asunto.",
                "cuerpo", "string", "Texto del correo."));
        t.put(def("buscar_contacto", "Busca en la agenda de contactos y devuelve nombres y números.", "nombre",
                "nombre", "string", "Nombre o parte del nombre."));
        t.put(def("crear_evento",
                "Abre el calendario con un evento nuevo ya rellenado para que el usuario lo guarde. Para recordatorios en otra fecha.", "titulo,inicio",
                "titulo", "string", "Título del evento.",
                "inicio", "string", "Fecha y hora de inicio, formato 'AAAA-MM-DD HH:MM' (24 h).",
                "duracion_min", "integer", "Duración en minutos (por defecto 60).",
                "lugar", "string", "Lugar (opcional)."));
        t.put(def("leer_agenda", "Devuelve los próximos eventos del calendario del usuario.", null,
                "dias", "integer", "Cuántos días hacia adelante mirar (por defecto 2, máximo 14)."));
        t.put(def("abrir_mapa", "Abre el mapa para buscar un lugar o iniciar la navegación hasta él.", "destino",
                "destino", "string", "Lugar, dirección o tipo de sitio ('farmacias cerca').",
                "navegar", "boolean", "true para iniciar la ruta paso a paso."));
        t.put(def("abrir_ajustes",
                "Abre una pantalla concreta de los ajustes del teléfono. Android no deja a las apps encender o apagar wifi, Bluetooth o datos: se abre la pantalla y el usuario toca el interruptor.", "seccion",
                "seccion", "string", "Una de: wifi, bluetooth, datos, avion, ubicacion, pantalla, sonido, bateria, apps, almacenamiento, fecha, nfc, accesibilidad, seguridad, general."));
        t.put(def("brillo", "Ajusta el brillo de la pantalla.", "porcentaje",
                "porcentaje", "integer", "Nivel de 1 a 100."));
        t.put(def("abrir_camara", "Abre la cámara lista para tomar una foto o grabar un video.", null,
                "modo", "string", "foto (por defecto) o video."));
        t.put(def("copiar", "Copia un texto al portapapeles.", "texto",
                "texto", "string", "Texto a copiar."));
        t.put(def("compartir", "Abre el menú de compartir de Android con un texto.", "texto",
                "texto", "string", "Texto a compartir."));
        t.put(def("limpiar_notificaciones", "Descarta todas las notificaciones que se pueden descartar.", null));
        t.put(def("desinstalar_app", "Abre el diálogo del sistema para desinstalar una app; el usuario confirma.", "nombre",
                "nombre", "string", "Nombre de la app."));
        t.put(def("clima", "Devuelve el clima actual y el pronóstico de 3 días de una ciudad, para responder en el chat.", "ciudad",
                "ciudad", "string", "Nombre de la ciudad (añade el país si es ambiguo)."));
        t.put(def("wikipedia", "Devuelve el resumen de Wikipedia sobre un tema, para responder en el chat datos enciclopédicos.", "tema",
                "tema", "string", "Tema a consultar."));
        t.put(def("recordar",
                "Guarda de forma permanente un dato del usuario (nombres de familiares, su ciudad, preferencias). Queda disponible en todas las conversaciones futuras.", "dato",
                "dato", "string", "El dato en una frase corta y autocontenida."));
        t.put(def("olvidar", "Borra de la memoria permanente los datos que contengan un texto.", "texto",
                "texto", "string", "Palabra o frase que identifica el dato a borrar."));
    }

    /** props: tríos nombre, tipo, descripción. required: nombres separados por coma, o null. */
    private static JSONObject def(String name, String desc, String required, String... props) throws Exception {
        JSONObject p = new JSONObject();
        for (int i = 0; i + 2 < props.length; i += 3) {
            p.put(props[i], new JSONObject().put("type", props[i + 1]).put("description", props[i + 2]));
        }
        JSONArray req = new JSONArray();
        if (required != null) for (String r : required.split(",")) req.put(r);
        JSONObject schema = new JSONObject().put("type", "object").put("properties", p)
                .put("required", req).put("additionalProperties", false);
        return new JSONObject().put("name", name).put("description", desc).put("input_schema", schema);
    }

    /** Texto de "estoy haciendo…" para el indicador de escritura; null si no es de aquí. */
    static String status(String tool, JSONObject in) {
        switch (tool) {
            case "estado_telefono": return "Mirando el teléfono…";
            case "crear_alarma": return "Programando alarma…";
            case "linterna": return in.optBoolean("encender", true) ? "Encendiendo linterna…" : "Apagando linterna…";
            case "volumen": return "Ajustando volumen…";
            case "control_multimedia": return "Controlando la música…";
            case "reproducir_musica": return "Buscando música…";
            case "enviar_whatsapp": return "Preparando WhatsApp…";
            case "enviar_sms": return "Preparando SMS…";
            case "enviar_correo": return "Preparando correo…";
            case "buscar_contacto": return "Buscando contacto…";
            case "crear_evento": return "Abriendo calendario…";
            case "leer_agenda": return "Leyendo tu agenda…";
            case "abrir_mapa": return "Abriendo mapa…";
            case "abrir_ajustes": return "Abriendo ajustes…";
            case "brillo": return "Ajustando brillo…";
            case "abrir_camara": return "Abriendo cámara…";
            case "copiar": return "Copiando…";
            case "compartir": return "Abriendo compartir…";
            case "limpiar_notificaciones": return "Limpiando notificaciones…";
            case "desinstalar_app": return "Abriendo desinstalación…";
            case "clima": return "Consultando el clima…";
            case "wikipedia": return "Consultando Wikipedia…";
            case "recordar": return "Guardando en memoria…";
            case "olvidar": return "Borrando de memoria…";
            default: return null;
        }
    }

    // ------------------------------------------------------------------ ejecución

    /** Devuelve el resultado, o null si la herramienta no es de esta clase. */
    static String run(Context c, String name, JSONObject in) throws Exception {
        switch (name) {
            case "estado_telefono": return estado(c);
            case "crear_alarma": return alarma(c, in.optInt("hora", -1), in.optInt("minutos", 0), in.optString("etiqueta", ""));
            case "linterna": return linterna(c, in.optBoolean("encender", true));
            case "volumen": return volumen(c, in.optInt("porcentaje", -1), in.optString("canal", "multimedia"));
            case "control_multimedia": return multimedia(c, in.optString("accion", ""));
            case "reproducir_musica": return musica(c, in.optString("consulta", ""));
            case "enviar_whatsapp": return whatsapp(c, in.optString("a", ""), in.optString("mensaje", ""));
            case "enviar_sms": return sms(c, in.optString("a", ""), in.optString("mensaje", ""));
            case "enviar_correo": return correo(c, in.optString("para", ""), in.optString("asunto", ""), in.optString("cuerpo", ""));
            case "buscar_contacto": return contactos(c, in.optString("nombre", ""));
            case "crear_evento": return evento(c, in.optString("titulo", ""), in.optString("inicio", ""),
                    in.optInt("duracion_min", 60), in.optString("lugar", ""));
            case "leer_agenda": return agenda(c, in.optInt("dias", 2));
            case "abrir_mapa": return mapa(c, in.optString("destino", ""), in.optBoolean("navegar", false));
            case "abrir_ajustes": return ajustes(c, in.optString("seccion", "general"));
            case "brillo": return brillo(c, in.optInt("porcentaje", -1));
            case "abrir_camara": return camara(c, in.optString("modo", "foto"));
            case "copiar": return copiar(c, in.optString("texto", ""));
            case "compartir": return compartir(c, in.optString("texto", ""));
            case "limpiar_notificaciones": return NotifListener.clearAll()
                    ? "Notificaciones descartadas." : "No tengo acceso a las notificaciones; se concede en los ajustes de Dime.";
            case "desinstalar_app": return desinstalar(c, in.optString("nombre", ""));
            case "clima": return clima(in.optString("ciudad", ""));
            case "wikipedia": return wikipedia(in.optString("tema", ""));
            case "recordar": return recordar(c, in.optString("dato", ""));
            case "olvidar": return olvidar(c, in.optString("texto", ""));
            default: return null;
        }
    }

    private static boolean start(Context c, Intent i) {
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String estado(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ahora: ").append(new SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", new Locale("es")).format(new Date()));
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (level >= 0 && scale > 0) {
                sb.append(". Batería: ").append(level * 100 / scale).append(" %");
                if (st == BatteryManager.BATTERY_STATUS_CHARGING) sb.append(" (cargando)");
                if (st == BatteryManager.BATTERY_STATUS_FULL) sb.append(" (llena)");
            }
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            sb.append(". Conexión: ").append(nc == null ? "sin red"
                    : nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                    : nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "datos móviles" : "otra");
        } catch (Exception ignored) {
        }
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            sb.append(". Volumen multimedia: ").append(max > 0 ? am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max : 0).append(" %");
            int rm = am.getRingerMode();
            sb.append(". Timbre: ").append(rm == AudioManager.RINGER_MODE_SILENT ? "silencio"
                    : rm == AudioManager.RINGER_MODE_VIBRATE ? "vibración" : "con sonido");
        } catch (Exception ignored) {
        }
        return sb.append(".").toString();
    }

    private static String alarma(Context c, int hora, int minutos, String etiqueta) {
        if (hora < 0 || hora > 23 || minutos < 0 || minutos > 59) return "Hora inválida: necesito hora (0-23) y minutos (0-59).";
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hora)
                .putExtra(AlarmClock.EXTRA_MINUTES, minutos)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (!etiqueta.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta);
        return start(c, i) ? String.format(Locale.US, "Alarma puesta a las %02d:%02d.", hora, minutos)
                : "No hay app de reloj que acepte alarmas.";
    }

    private static String linterna(Context c, boolean on) {
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash != null && flash) {
                    cm.setTorchMode(id, on);
                    return on ? "Linterna encendida." : "Linterna apagada.";
                }
            }
            return "Este teléfono no tiene linterna.";
        } catch (Exception e) {
            return "No pude controlar la linterna: " + e.getMessage();
        }
    }

    private static String volumen(Context c, int pct, String canal) {
        if (pct < 0 || pct > 100) return "Indica un porcentaje de 0 a 100.";
        int stream = canal.startsWith("timbre") ? AudioManager.STREAM_RING
                : canal.startsWith("alarma") ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(stream);
            am.setStreamVolume(stream, Math.round(max * pct / 100f), AudioManager.FLAG_SHOW_UI);
            return "Volumen de " + (stream == AudioManager.STREAM_RING ? "timbre" : stream == AudioManager.STREAM_ALARM ? "alarma" : "multimedia")
                    + " al " + pct + " %.";
        } catch (SecurityException e) {
            return "Android no me deja cambiar ese volumen mientras 'No molestar' está activo.";
        }
    }

    private static String multimedia(Context c, String accion) {
        int key;
        switch (accion) {
            case "reproducir": key = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pausar": key = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "siguiente": key = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "anterior": key = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            default: return "Acción desconocida. Usa reproducir, pausar, siguiente o anterior.";
        }
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
        return "Hecho: " + accion + ".";
    }

    private static String musica(Context c, String q) {
        if (q.trim().isEmpty()) return "Dime qué quieres escuchar.";
        Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                .putExtra(SearchManager.QUERY, q);
        if (start(c, i)) return "Le pedí a la app de música que reproduzca: " + q + ".";
        Intent yt = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
        return start(c, yt) ? "No hay app de música compatible; abrí la búsqueda en YouTube." : "No encontré con qué reproducir música.";
    }

    /** Resuelve "a" (nombre o número) a {etiqueta, número}; devuelve un mensaje de error en [2] si falla. */
    private static String[] destinatario(Context c, String a) {
        String s = a.trim();
        if (s.isEmpty()) return new String[]{null, null, "Falta a quién va dirigido."};
        if (s.matches("[+()\\-\\s0-9]{4,}")) return new String[]{s, s, null};
        String falta = Tools.sinPermisoContactos(c);
        if (falta != null) return new String[]{null, null, falta};
        String[] hit = Tools.buscarContacto(c, s);
        if (hit == null) return new String[]{null, null, "No hay ningún contacto que coincida con \"" + a + "\"."};
        return new String[]{hit[0], hit[1], null};
    }

    /** Número en formato internacional solo con dígitos (lo que pide wa.me). */
    private static String e164Digits(Context c, String numero) {
        String raw = numero.replaceAll("[^+0-9]", "");
        if (raw.startsWith("+")) return raw.substring(1);
        String iso = "";
        try {
            iso = ((TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE)).getSimCountryIso();
        } catch (Exception ignored) {
        }
        if (iso == null || iso.isEmpty()) iso = Locale.getDefault().getCountry();
        String e = PhoneNumberUtils.formatNumberToE164(raw, iso.toUpperCase(Locale.ROOT));
        return e != null ? e.replace("+", "") : raw;
    }

    private static String whatsapp(Context c, String a, String mensaje) {
        String[] d = destinatario(c, a);
        if (d[2] != null) return d[2];
        Uri uri = Uri.parse("https://wa.me/" + e164Digits(c, d[1]) + "?text=" + Uri.encode(mensaje));
        boolean ok = start(c, new Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
                || start(c, new Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp.w4b"))
                || start(c, new Intent(Intent.ACTION_VIEW, uri));
        return ok ? "WhatsApp abierto en el chat de " + d[0] + " con el mensaje escrito. El usuario debe pulsar enviar."
                : "No pude abrir WhatsApp.";
    }

    private static String sms(Context c, String a, String mensaje) {
        String[] d = destinatario(c, a);
        if (d[2] != null) return d[2];
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + d[1].replaceAll("\\s", ""))).putExtra("sms_body", mensaje);
        return start(c, i) ? "SMS para " + d[0] + " escrito. El usuario debe pulsar enviar." : "No hay app de mensajes.";
    }

    private static String correo(Context c, String para, String asunto, String cuerpo) {
        Uri uri = Uri.parse("mailto:" + Uri.encode(para.trim(), "@") + "?subject=" + Uri.encode(asunto) + "&body=" + Uri.encode(cuerpo));
        return start(c, new Intent(Intent.ACTION_SENDTO, uri)) ? "Borrador de correo abierto. El usuario debe pulsar enviar."
                : "No hay app de correo configurada.";
    }

    private static String contactos(Context c, String nombre) {
        String falta = Tools.sinPermisoContactos(c);
        if (falta != null) return falta;
        String q = Apps.norm(nombre);
        if (q.isEmpty()) return "Dime qué nombre buscar.";
        String[] cols = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER};
        StringBuilder sb = new StringBuilder();
        int n = 0;
        try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols, null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)) {
            while (cur != null && cur.moveToNext() && n < 8) {
                if (!Apps.norm(cur.getString(0)).contains(q)) continue;
                String line = cur.getString(0) + ": " + cur.getString(1);
                if (sb.indexOf(line) >= 0) continue;
                sb.append(n++ > 0 ? "; " : "").append(line);
            }
        }
        return n == 0 ? "Ningún contacto contiene \"" + nombre + "\"." : "Contactos: " + sb;
    }

    private static String evento(Context c, String titulo, String inicio, int durMin, String lugar) {
        long begin;
        try {
            begin = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(inicio.trim().replace('T', ' ')).getTime();
        } catch (Exception e) {
            return "No entendí la fecha. Usa el formato AAAA-MM-DD HH:MM.";
        }
        Intent i = new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, titulo)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + Math.max(5, durMin) * 60_000L);
        if (!lugar.isEmpty()) i.putExtra(CalendarContract.Events.EVENT_LOCATION, lugar);
        return start(c, i) ? "Calendario abierto con el evento \"" + titulo + "\" rellenado. El usuario debe pulsar guardar."
                : "No hay app de calendario.";
    }

    private static String agenda(Context c, int dias) {
        if (c.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            Tools.ask(Manifest.permission.READ_CALENDAR);
            return "Falta el permiso de calendario. Acabo de mostrarle al usuario el diálogo para concederlo: pídele que lo acepte y repita la petición.";
        }
        long now = System.currentTimeMillis();
        Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(b, now);
        ContentUris.appendId(b, now + Math.max(1, Math.min(14, dias)) * 86_400_000L);
        String[] cols = {CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION};
        SimpleDateFormat f = new SimpleDateFormat("EEE d MMM HH:mm", new Locale("es"));
        SimpleDateFormat fd = new SimpleDateFormat("EEE d MMM", new Locale("es"));
        StringBuilder sb = new StringBuilder();
        int n = 0;
        try (Cursor cur = c.getContentResolver().query(b.build(), cols, null, null, CalendarContract.Instances.BEGIN + " ASC")) {
            while (cur != null && cur.moveToNext() && n < 20) {
                boolean allDay = cur.getInt(2) == 1;
                sb.append(n++ > 0 ? "; " : "")
                        .append(allDay ? fd.format(new Date(cur.getLong(1))) + " (todo el día)" : f.format(new Date(cur.getLong(1))))
                        .append(" — ").append(cur.getString(0));
                String loc = cur.getString(3);
                if (loc != null && !loc.isEmpty()) sb.append(" @ ").append(loc);
            }
        }
        return n == 0 ? "No hay eventos en los próximos " + dias + " días." : "Eventos: " + sb;
    }

    private static String mapa(Context c, String destino, boolean navegar) {
        if (destino.trim().isEmpty()) return "Dime qué lugar buscar.";
        Uri uri = Uri.parse((navegar ? "google.navigation:q=" : "geo:0,0?q=") + Uri.encode(destino));
        if (start(c, new Intent(Intent.ACTION_VIEW, uri))) return navegar ? "Navegación iniciada hacia " + destino + "." : "Mapa abierto en " + destino + ".";
        Uri web = Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(destino));
        return start(c, new Intent(Intent.ACTION_VIEW, web)) ? "Abrí el mapa en el navegador." : "No hay app de mapas.";
    }

    private static String ajustes(Context c, String seccion) {
        String action;
        switch (Apps.norm(seccion)) {
            case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
            case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
            case "datos": action = Settings.ACTION_DATA_ROAMING_SETTINGS; break;
            case "avion": action = Settings.ACTION_AIRPLANE_MODE_SETTINGS; break;
            case "ubicacion": action = Settings.ACTION_LOCATION_SOURCE_SETTINGS; break;
            case "pantalla": action = Settings.ACTION_DISPLAY_SETTINGS; break;
            case "sonido": action = Settings.ACTION_SOUND_SETTINGS; break;
            case "bateria": action = Settings.ACTION_BATTERY_SAVER_SETTINGS; break;
            case "apps": action = Settings.ACTION_APPLICATION_SETTINGS; break;
            case "almacenamiento": action = Settings.ACTION_INTERNAL_STORAGE_SETTINGS; break;
            case "fecha": action = Settings.ACTION_DATE_SETTINGS; break;
            case "nfc": action = Settings.ACTION_NFC_SETTINGS; break;
            case "accesibilidad": action = Settings.ACTION_ACCESSIBILITY_SETTINGS; break;
            case "seguridad": action = Settings.ACTION_SECURITY_SETTINGS; break;
            default: action = Settings.ACTION_SETTINGS;
        }
        if (start(c, new Intent(action))) return "Ajustes de " + seccion + " abiertos; el usuario cambia lo que necesite.";
        return start(c, new Intent(Settings.ACTION_SETTINGS)) ? "Esa pantalla no existe en este teléfono; abrí los ajustes generales." : "No pude abrir los ajustes.";
    }

    private static String brillo(Context c, int pct) {
        if (pct < 1 || pct > 100) return "Indica un porcentaje de 1 a 100.";
        if (!Settings.System.canWrite(c)) {
            start(c, new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName())));
            return "Para cambiar el brillo Dime necesita el permiso 'Modificar ajustes del sistema'. Abrí esa pantalla: pídele al usuario que lo active y repita.";
        }
        Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(1, Math.round(255 * pct / 100f)));
        return "Brillo al " + pct + " %.";
    }

    private static String camara(Context c, String modo) {
        boolean video = modo.startsWith("vid");
        return start(c, new Intent(video ? MediaStore.INTENT_ACTION_VIDEO_CAMERA : MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                ? "Cámara abierta en modo " + (video ? "video" : "foto") + "." : "No pude abrir la cámara.";
    }

    private static String copiar(final Context c, final String texto) {
        if (texto.isEmpty()) return "No hay texto que copiar.";
        new Handler(Looper.getMainLooper()).post(() -> {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Dime", texto));
        });
        return "Copiado al portapapeles.";
    }

    private static String compartir(Context c, String texto) {
        if (texto.isEmpty()) return "No hay texto que compartir.";
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto);
        return start(c, Intent.createChooser(send, "Compartir")) ? "Menú de compartir abierto." : "No pude abrir el menú de compartir.";
    }

    private static String desinstalar(Context c, String nombre) {
        List<Apps.App> found = Apps.search(nombre, 6);
        Apps.App best = Apps.best(found);
        if (best == null) return found.isEmpty() ? "No encontré ninguna app parecida a \"" + nombre + "\"." : "Hay varias parecidas; pregunta cuál.";
        return start(c, new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + best.pkg)))
                ? "Diálogo de desinstalación de " + best.label + " abierto; el usuario confirma." : "No pude abrir la desinstalación.";
    }

    // ------------------------------------------------------------------ internet (sin API key)

    private static String get(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            con.setRequestProperty("User-Agent", "Dime-launcher/1.0 (Android)");
            if (con.getResponseCode() >= 400) throw new Exception("HTTP " + con.getResponseCode());
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            con.disconnect();
        }
    }

    private static String wmo(int code) {
        if (code == 0) return "despejado";
        if (code <= 2) return "parcialmente nublado";
        if (code == 3) return "nublado";
        if (code <= 48) return "niebla";
        if (code <= 57) return "llovizna";
        if (code <= 67) return "lluvia";
        if (code <= 77) return "nieve";
        if (code <= 82) return "chubascos";
        if (code <= 86) return "chubascos de nieve";
        return "tormenta";
    }

    private static String clima(String ciudad) {
        if (ciudad.trim().isEmpty()) return "Necesito el nombre de la ciudad. Si el usuario no la dijo y no está en su memoria, pregúntasela.";
        try {
            JSONArray res = new JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=es&name="
                    + Uri.encode(ciudad))).optJSONArray("results");
            if ((res == null || res.length() == 0) && ciudad.contains(",")) {
                // El buscador no entiende "Ciudad, País": se reintenta solo con la ciudad.
                res = new JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=es&name="
                        + Uri.encode(ciudad.substring(0, ciudad.indexOf(',')).trim()))).optJSONArray("results");
            }
            if (res == null || res.length() == 0) return "No encontré la ciudad \"" + ciudad + "\".";
            JSONObject g = res.getJSONObject(0);
            JSONObject w = new JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=" + g.getDouble("latitude")
                    + "&longitude=" + g.getDouble("longitude")
                    + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                    + "&timezone=auto&forecast_days=3"));
            JSONObject cur = w.getJSONObject("current"), d = w.getJSONObject("daily");
            StringBuilder sb = new StringBuilder();
            sb.append(g.optString("name")).append(", ").append(g.optString("country")).append(". Ahora: ")
                    .append(wmo(cur.optInt("weather_code"))).append(", ").append(cur.optDouble("temperature_2m")).append(" °C (sensación ")
                    .append(cur.optDouble("apparent_temperature")).append(" °C), humedad ").append(cur.optInt("relative_humidity_2m"))
                    .append(" %, viento ").append(cur.optDouble("wind_speed_10m")).append(" km/h. Pronóstico: ");
            JSONArray days = d.getJSONArray("time");
            for (int i = 0; i < days.length(); i++) {
                sb.append(i > 0 ? "; " : "").append(days.getString(i)).append(": ")
                        .append(wmo(d.getJSONArray("weather_code").optInt(i))).append(", ")
                        .append(d.getJSONArray("temperature_2m_min").optDouble(i)).append("–")
                        .append(d.getJSONArray("temperature_2m_max").optDouble(i)).append(" °C, prob. lluvia ")
                        .append(d.getJSONArray("precipitation_probability_max").optInt(i)).append(" %");
            }
            return sb.append(".").toString();
        } catch (Exception e) {
            return "No pude consultar el clima (¿sin internet?): " + e.getMessage();
        }
    }

    private static String wikipedia(String tema) {
        if (tema.trim().isEmpty()) return "Dime qué tema consultar.";
        try {
            JSONObject q = new JSONObject(get("https://es.wikipedia.org/w/api.php?action=query&generator=search&gsrlimit=1"
                    + "&prop=extracts&exintro=1&explaintext=1&format=json&gsrsearch=" + Uri.encode(tema))).optJSONObject("query");
            JSONObject pages = q == null ? null : q.optJSONObject("pages");
            if (pages == null) return "Wikipedia no tiene resultados para \"" + tema + "\".";
            Iterator<String> it = pages.keys();
            JSONObject p = pages.getJSONObject(it.next());
            String ex = p.optString("extract", "").trim();
            if (ex.length() > 1500) ex = ex.substring(0, 1500) + "…";
            return "Wikipedia — " + p.optString("title") + ": " + (ex.isEmpty() ? "(sin resumen)" : ex);
        } catch (Exception e) {
            return "No pude consultar Wikipedia (¿sin internet?): " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------ memoria permanente

    /** Los datos guardados, como viñetas para el prompt; cadena vacía si no hay. */
    static String memoryBlock(Context c) {
        JSONArray m = Store.loadArray(c, MEMORY_FILE);
        if (m.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < m.length(); i++) sb.append("- ").append(m.optString(i)).append("\n");
        return sb.toString();
    }

    private static String recordar(Context c, String dato) {
        String d = dato.trim();
        if (d.isEmpty()) return "No hay nada que guardar.";
        JSONArray m = Store.loadArray(c, MEMORY_FILE);
        for (int i = 0; i < m.length(); i++) if (m.optString(i).equalsIgnoreCase(d)) return "Ya lo tenía guardado.";
        if (m.length() >= 60) return "La memoria está llena (60 datos). Borra alguno con olvidar.";
        m.put(d.length() > 300 ? d.substring(0, 300) : d);
        Store.saveArray(c, MEMORY_FILE, m);
        return "Guardado en la memoria permanente.";
    }

    private static String olvidar(Context c, String texto) {
        String q = Apps.norm(texto);
        if (q.isEmpty()) return "Dime qué dato borrar.";
        JSONArray m = Store.loadArray(c, MEMORY_FILE), keep = new JSONArray();
        int removed = 0;
        for (int i = 0; i < m.length(); i++) {
            if (Apps.norm(m.optString(i)).contains(q)) removed++;
            else keep.put(m.optString(i));
        }
        if (removed == 0) return "No había ningún dato guardado con \"" + texto + "\".";
        Store.saveArray(c, MEMORY_FILE, keep);
        return "Borré " + removed + (removed == 1 ? " dato." : " datos.");
    }
}
