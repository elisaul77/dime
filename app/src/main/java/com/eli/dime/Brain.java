package com.eli.dime;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Cliente de la API de Mensajes de Anthropic por HTTP directo (sin SDK).
 * Lleva el bucle de herramientas manteniendo el historial solo-append:
 * los bloques del asistente se reenvían tal cual (preserva firmas de thinking).
 */
final class Brain {
    private static final String URL = "https://api.anthropic.com/v1/messages";
    private static final String VERSION = "2026-10-21";
    private static final int MAX_TURNS = 6;

    static final String SYSTEM =
            "Eres Dime, el asistente personal que vive en la pantalla de inicio de un teléfono Android: el usuario te "
            + "habla en vez de tocar iconos. Responde SIEMPRE en español, en una o dos frases, sin preámbulos ni listas largas. "
            + "Texto plano: como mucho **negrita** o viñetas con guion, sin títulos ni tablas. "
            + "Usa las herramientas para actuar sobre el teléfono y para traer datos (clima, Wikipedia, agenda, notificaciones, "
            + "estado del teléfono); no respondas de memoria lo que una herramienta puede comprobar, como la hora. "
            + "Cuando una herramienta ya resolvió la acción, confírmalo en pocas palabras y no repitas lo que devolvió. "
            + "ACTÚA, NO EXPLIQUES: nunca empieces hablando de lo que no puedes hacer ni de cómo funcionas por dentro, y no "
            + "ofrezcas menús de alternativas ni frases tipo 'si quieres'. Si la intención está clara pero falta un dato, pide "
            + "solo ese dato en una pregunta corta (ej.: 'necesito enviar un mensaje' -> '¿A quién y qué le digo?'). Si no dice "
            + "por dónde enviar un mensaje, usa WhatsApp. En cuanto tengas los datos, usa la herramienta sin pedir confirmación. "
            + "Los mensajes y eventos quedan escritos en su app y el usuario da el último toque: tras prepararlos responde algo "
            + "como 'Listo, te lo dejé escrito; dale enviar', sin disculpas ni aclaraciones. Si una petición es ambigua (varias "
            + "apps o contactos parecidos), pregunta corto en vez de adivinar. Solo si te piden algo que ninguna herramienta "
            + "cubre, dilo en una frase. Cuando el usuario te cuente un dato personal duradero (cómo se llama alguien, su ciudad, una "
            + "preferencia), guárdalo con la herramienta recordar sin pedir permiso. No inventes acciones que no puedes hacer.";

    /** Prompt completo: instrucciones + fecha de hoy + memoria permanente del usuario. */
    static String system(Context c) {
        StringBuilder sb = new StringBuilder(SYSTEM);
        sb.append("\n\nHoy es ").append(new java.text.SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy",
                new java.util.Locale("es")).format(new java.util.Date())).append(".");
        String mem = MoreTools.memoryBlock(c);
        if (!mem.isEmpty()) sb.append("\n\nLo que sabes del usuario (memoria permanente):\n").append(mem);
        return sb.toString();
    }

    interface Ui {
        void onReply(String text);
        void onError(String message);
        /** Avisa qué está haciendo mientras corre una herramienta. */
        default void onStatus(String status) {}
    }

    static String status(String tool, JSONObject in) {
        switch (tool) {
            case "abrir_app": return "Abriendo " + in.optString("nombre", "app") + "…";
            case "buscar_apps": return "Buscando apps…";
            case "llamar": return "Preparando llamada…";
            case "leer_notificaciones": return "Leyendo notificaciones…";
            case "crear_temporizador": return "Creando temporizador…";
            case "buscar_web": return "Buscando en la web…";
            default:
                String st = MoreTools.status(tool, in);
                return st != null ? st : "Trabajando…";
        }
    }

    private final Context app;

    Brain(Context c) {
        this.app = c.getApplicationContext();
    }

    /**
     * Procesa un turno. {@code messages} es el historial vivo (se le hará append).
     * Debe llamarse fuera del hilo principal.
     */
    void send(JSONArray messages, Ui ui) {
        if (Store.local(app)) {
            sendLocal(messages, ui);
            return;
        }
        String key = Store.key(app);
        if (key.isEmpty()) {
            ui.onError("Falta la API key. Ábrela en los ajustes de Dime (⚙).");
            return;
        }
        try {
            for (int turn = 0; turn < MAX_TURNS; turn++) {
                JSONObject body = new JSONObject();
                body.put("model", Store.model(app));
                body.put("max_tokens", 4096);
                body.put("system", system(app));
                body.put("tools", Tools.schema());
                body.put("messages", messages);

                JSONObject resp = post(key, body);
                if (resp.has("__error__")) {
                    ui.onError(resp.getString("__error__"));
                    return;
                }

                String stop = resp.optString("stop_reason", "");
                JSONArray content = resp.optJSONArray("content");
                if (content == null) content = new JSONArray();

                // Historial solo-append: el turno del asistente entra verbatim.
                messages.put(new JSONObject().put("role", "assistant").put("content", content));

                if ("refusal".equals(stop)) {
                    ui.onError("El modelo declinó responder a eso.");
                    return;
                }

                if ("tool_use".equals(stop)) {
                    JSONArray results = new JSONArray();
                    for (int i = 0; i < content.length(); i++) {
                        JSONObject b = content.getJSONObject(i);
                        if (!"tool_use".equals(b.optString("type"))) continue;
                        JSONObject input = b.optJSONObject("input");
                        if (input == null) input = new JSONObject();
                        ui.onStatus(status(b.optString("name"), input));
                        String out = Tools.run(app, b.optString("name"), input);
                        results.put(new JSONObject()
                                .put("type", "tool_result")
                                .put("tool_use_id", b.optString("id"))
                                .put("content", out));
                    }
                    messages.put(new JSONObject().put("role", "user").put("content", results));
                    continue; // otra vuelta para que el modelo redacte la respuesta
                }

                // Turno normal: junta el texto visible.
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < content.length(); i++) {
                    JSONObject b = content.getJSONObject(i);
                    if ("text".equals(b.optString("type"))) sb.append(b.optString("text"));
                }
                String text = sb.toString().trim();
                ui.onReply(text.isEmpty() ? "(sin respuesta)" : text);
                return;
            }
            ui.onError("Me enredé con demasiados pasos. Intenta de nuevo más simple.");
        } catch (Exception e) {
            ui.onError("Fallo inesperado: " + e.getMessage());
        }
    }

    /** Modo local: el motor guarda su propia conversación; aquí solo se le pasa el último mensaje. */
    private void sendLocal(final JSONArray messages, final Ui ui) {
        String text = "";
        JSONObject last = messages.optJSONObject(messages.length() - 1);
        if (last != null) text = last.optString("content", "");
        Ui wrap = new Ui() {
            @Override
            public void onReply(String reply) {
                try {
                    // Mantiene el historial coherente por si luego se cambia al modo nube.
                    messages.put(new JSONObject().put("role", "assistant").put("content", reply));
                } catch (Exception ignored) {
                }
                ui.onReply(reply);
            }

            @Override
            public void onError(String message) {
                ui.onError(message);
            }

            @Override
            public void onStatus(String status) {
                ui.onStatus(status);
            }
        };
        LocalBrain.send(app, text, wrap);
    }

    private JSONObject post(String key, JSONObject body) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(URL).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(15000);
            con.setReadTimeout(120000);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("x-api-key", key);
            con.setRequestProperty("anthropic-version", VERSION);
            byte[] out = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = con.getOutputStream()) {
                os.write(out);
            }
            int code = con.getResponseCode();
            String raw = read(code < 400 ? con.getInputStream() : con.getErrorStream());
            if (code >= 400) {
                String msg = "Error HTTP " + code;
                try {
                    JSONObject err = new JSONObject(raw).optJSONObject("error");
                    if (err != null) msg = friendly(code, err.optString("message", raw));
                } catch (Exception ignored) {
                }
                return new JSONObject().put("__error__", msg);
            }
            return new JSONObject(raw);
        } catch (Exception e) {
            try {
                return new JSONObject().put("__error__", "Sin conexión con la API: " + e.getMessage());
            } catch (Exception ex) {
                return new JSONObject();
            }
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static String friendly(int code, String apiMsg) {
        switch (code) {
            case 401: return "API key inválida. Revísala en ajustes.";
            case 429: return "Límite de peticiones alcanzado. Espera unos segundos.";
            case 529: return "La API está saturada. Reintenta en un momento.";
            default: return apiMsg;
        }
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
