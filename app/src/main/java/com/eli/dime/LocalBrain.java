package com.eli.dime;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.Content;
import com.google.ai.edge.litertlm.Contents;
import com.google.ai.edge.litertlm.Conversation;
import com.google.ai.edge.litertlm.ConversationConfig;
import com.google.ai.edge.litertlm.Engine;
import com.google.ai.edge.litertlm.EngineConfig;
import com.google.ai.edge.litertlm.Message;
import com.google.ai.edge.litertlm.OpenApiTool;
import com.google.ai.edge.litertlm.SamplerConfig;
import com.google.ai.edge.litertlm.ToolKt;
import com.google.ai.edge.litertlm.ToolProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Cerebro local: un modelo .litertlm corriendo en el teléfono con LiteRT-LM.
 * Sin internet ni API key. Las herramientas de {@link Tools} se exponen como OpenApiTool y la
 * librería hace el bucle de llamadas. La conversación vive dentro del motor (no usa el historial JSON).
 */
final class LocalBrain {
    private static Engine engine;
    private static Conversation conv;
    private static String loadedPath;
    private static boolean onGpu;
    private static volatile Brain.Ui current;

    private LocalBrain() {}

    /** Procesa un turno. Bloquea mientras genera: llamar fuera del hilo principal. */
    static synchronized void send(Context app, String text, Brain.Ui ui) {
        File model = LocalModels.active(app);
        if (model == null) {
            ui.onError("No hay un modelo local listo. Descárgalo o impórtalo en los ajustes de Dime.");
            return;
        }
        current = ui;
        try {
            ensureLoaded(app, model, ui);
            Message m = conv.sendMessage(text);
            StringBuilder sb = new StringBuilder();
            for (Content c : m.getContents().getContents()) {
                if (c instanceof Content.Text) sb.append(((Content.Text) c).getText());
            }
            // La primera respuesta completa en GPU confirma que ese backend funciona en este teléfono.
            if (onGpu) Store.prefs(app).edit().putBoolean("gpu_pending", false).apply();
            String out = sb.toString().trim();
            ui.onReply(out.isEmpty() ? "(sin respuesta)" : out);
        } catch (Throwable t) {
            // Lo más habitual es contexto lleno: se reinicia la conversación para poder seguir.
            try {
                newConversation(app);
            } catch (Throwable ignored) {
            }
            ui.onError("Fallo del modelo local: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
        } finally {
            current = null;
        }
    }

    private static void ensureLoaded(Context app, File model, Brain.Ui ui) throws Exception {
        if (engine != null && model.getAbsolutePath().equals(loadedPath)) {
            if (conv == null) newConversation(app);
            return;
        }
        release();
        ui.onStatus("Cargando " + LocalModels.label(model.getName()) + "…");
        SharedPreferences p = Store.prefs(app);
        // Si un intento anterior en GPU nunca llegó a responder (cierre nativo), no se repite.
        if (p.getBoolean("gpu_pending", false)) {
            p.edit().putBoolean("cpu_only", true).putBoolean("gpu_pending", false).commit();
        }
        Throwable gpuFail = null;
        if (!p.getBoolean("cpu_only", false)) {
            p.edit().putBoolean("gpu_pending", true).commit();
            try {
                open(app, model, new Backend.GPU());
                onGpu = true;
            } catch (Throwable t) {
                gpuFail = t;
                release();
                p.edit().putBoolean("cpu_only", true).putBoolean("gpu_pending", false).commit();
            }
        }
        if (engine == null) {
            if (gpuFail != null) ui.onStatus("Sin GPU, cargando en CPU…");
            open(app, model, new Backend.CPU());
            onGpu = false;
        }
        loadedPath = model.getAbsolutePath();
        newConversation(app);
    }

    private static void open(Context app, File model, Backend backend) {
        Engine e = new Engine(new EngineConfig(model.getAbsolutePath(), backend, null, null, null, null,
                app.getCacheDir().getAbsolutePath()));
        try {
            e.initialize();
        } catch (Throwable t) {
            try {
                e.close();
            } catch (Throwable ignored) {
            }
            throw t;
        }
        engine = e;
    }

    private static void newConversation(Context app) throws Exception {
        if (conv != null) {
            try {
                conv.close();
            } catch (Throwable ignored) {
            }
            conv = null;
        }
        if (engine == null) return;
        conv = engine.createConversation(new ConversationConfig(
                Contents.Companion.of(Brain.system(app)),
                Collections.<Message>emptyList(),
                tools(app),
                new SamplerConfig(40, 0.95, 0.6, 0),
                true));
    }

    /** Las herramientas esenciales (un modelo pequeño se confunde con todas), en formato OpenAPI. */
    private static List<ToolProvider> tools(final Context app) throws Exception {
        List<ToolProvider> out = new ArrayList<>();
        JSONArray schema = Tools.schemaCore();
        for (int i = 0; i < schema.length(); i++) {
            JSONObject t = schema.getJSONObject(i);
            final String name = t.getString("name");
            JSONObject params = new JSONObject(t.getJSONObject("input_schema").toString());
            params.remove("additionalProperties");
            final String desc = new JSONObject()
                    .put("name", name)
                    .put("description", t.getString("description"))
                    .put("parameters", params)
                    .toString();
            out.add(ToolKt.tool(new OpenApiTool() {
                @Override
                public String getToolDescriptionJsonString() {
                    return desc;
                }

                @Override
                public String execute(String args) {
                    JSONObject in;
                    try {
                        in = new JSONObject(args == null || args.isEmpty() ? "{}" : args);
                    } catch (Exception e) {
                        in = new JSONObject();
                    }
                    Brain.Ui u = current;
                    if (u != null) u.onStatus(Brain.status(name, in));
                    return Tools.run(app, name, in);
                }
            }));
        }
        return out;
    }

    /** Empieza una conversación nueva conservando el modelo cargado. */
    static synchronized void reset(Context app) {
        try {
            newConversation(app);
        } catch (Throwable ignored) {
        }
    }

    /** Libera el modelo de la memoria. */
    static synchronized void release() {
        try {
            if (conv != null) conv.close();
        } catch (Throwable ignored) {
        }
        conv = null;
        try {
            if (engine != null) engine.close();
        } catch (Throwable ignored) {
        }
        engine = null;
        loadedPath = null;
    }
}
