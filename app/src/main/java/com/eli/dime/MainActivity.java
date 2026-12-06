package com.eli.dime;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Launcher conversacional: la pantalla de inicio es un chat. */
public class MainActivity extends Activity {
    private static final int BG_TOP = 0xFF151A2B, BG_BOTTOM = 0xFF0A0B0F;
    private static final int CARD = 0xFF1D212C, STROKE = 0xFF2B3040;
    private static final int USER_A = 0xFF4F7DF5, USER_B = 0xFF6C5CE7;
    private static final int TXT = 0xFFF2F3F5, MUTED = 0xFF9AA0AD, ACCENT = 0xFF5B8CFF, ERR = 0xFFFF8E8E;

    private static final int KIND_BOT = 0, KIND_USER = 1, KIND_ERROR = 2;
    private static final int REQ_VOICE = 7, REQ_IMPORT = 8, REQ_BG = 9;
    private static final String BG_FILE = "fondo.jpg";
    /** Fondos predefinidos: nombre y degradado (arriba, abajo). */
    private static final String[] BG_NAMES = {"Noche (por defecto)", "Negro puro", "Océano", "Bosque", "Vino", "Grafito", "Atardecer"};
    private static final int[][] BG_COLORS = {
            {BG_TOP, BG_BOTTOM}, {0xFF000000, 0xFF000000}, {0xFF0F2A4A, 0xFF070D16}, {0xFF12301F, 0xFF070E0A},
            {0xFF3A1226, 0xFF0E060A}, {0xFF2A2D34, 0xFF111214}, {0xFF4A2A1A, 0xFF120A0F}};
    private static final long RELEASE_AFTER_MS = 10 * 60_000L;
    private static final long SESSION_IDLE_MS = 20 * 60_000L;
    private static final String LOG_FILE = "transcript.json";
    private static final int LOG_MAX = 30;
    private static final Pattern MD = Pattern.compile("\\*\\*(.+?)\\*\\*|`([^`]+)`");

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();
    private final List<ObjectAnimator> dotAnims = new ArrayList<>();
    private JSONArray log = new JSONArray();

    private ScrollView scroll;
    private LinearLayout column, chips;
    private HorizontalScrollView chipScroll;
    private EditText input;
    private ImageView send;
    private TextView battery;
    private View typing;
    private TextView typingStatus;
    private Dialog drawer;
    private Brain brain;
    private boolean busy;
    private long lastActivity;
    private Runnable settingsRefresh;
    /** Fuera de pantalla un rato: se saca el modelo local de la RAM. */
    private final Runnable releaseLocal = () -> io.execute(LocalBrain::release);

    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (level < 0 || scale <= 0) return;
            boolean charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
            battery.setText("  ·  " + (level * 100 / scale) + " %" + (charging ? " ⚡" : ""));
        }
    };

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        applyBackground();

        brain = new Brain(this);
        Tools.asker = perm -> ui.post(() -> askPermission(perm));
        setContentView(buildUi());
        restoreLog();
        greet();
        io.execute(() -> {
            Apps.refresh(this);
            ui.post(this::refreshChips);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(batteryRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        // Una home siempre vuelve "limpia": tras un rato sin uso empieza otra conversación
        // (además evita que el historial enviado a la API crezca sin límite).
        if (!busy && history.length() > 0 && System.currentTimeMillis() - lastActivity > SESSION_IDLE_MS) {
            clearHistory();
            dimAll();
            divider("nueva conversación");
        }
        io.execute(() -> {
            Apps.refreshIfStale(this);
            ui.post(this::refreshChips);
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        ui.removeCallbacks(releaseLocal);
    }

    @Override
    protected void onStop() {
        super.onStop();
        ui.postDelayed(releaseLocal, RELEASE_AFTER_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(batteryRx);
        } catch (Exception ignored) {
        }
    }

    /** Botón Inicio estando ya en Dime: volver al estado de reposo. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (drawer != null && drawer.isShowing()) drawer.dismiss();
        hideKeyboard();
        input.clearFocus();
        scrollDown();
    }

    @Override
    public void onBackPressed() {
        // Como launcher, "atrás" no debe cerrar ni salir a ningún lado.
        hideKeyboard();
    }

    // ------------------------------------------------------------------ construcción de la UI

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); // sin fondo propio: se ve el de la ventana (applyBackground)

        root.addView(buildHeader());

        scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.BOTTOM); // como un chat: lo último queda pegado a la caja de texto
        column.setPadding(dp(14), dp(8), dp(14), dp(10));
        scroll.addView(column);
        // Al abrirse el teclado, mantener a la vista el último mensaje.
        scroll.addOnLayoutChangeListener((v, l, t, r, bottom, ol, ot, or, oldBottom) -> {
            if (bottom < oldBottom) scrollDown();
        });
        root.addView(scroll);

        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(14), dp(2), dp(6), dp(2));
        chipScroll.addView(chips);
        root.addView(chipScroll);

        root.addView(buildInput());
        return root;
    }

    private View buildHeader() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(22), dp(14), dp(8), dp(6));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("h:mm");
        clock.setTextColor(TXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        left.addView(clock);

        LinearLayout sub = new LinearLayout(this);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE d 'de' MMMM");
        date.setFormat12Hour("EEEE d 'de' MMMM");
        date.setTextColor(MUTED);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        battery = new TextView(this);
        battery.setTextColor(MUTED);
        battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sub.addView(date);
        sub.addView(battery);
        left.addView(sub);

        bar.addView(left);
        bar.addView(iconBtn(R.drawable.ic_new, "Nueva conversación", v -> newConversation()));
        bar.addView(iconBtn(R.drawable.ic_apps, "Todas las apps", v -> openDrawer()));
        bar.addView(iconBtn(R.drawable.ic_tune, "Ajustes de Dime", v -> openSettings()));
        return bar;
    }

    private View buildInput() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.BOTTOM);
        box.setPadding(dp(12), dp(6), dp(12), dp(14));

        input = new EditText(this);
        input.setHint("Dime qué necesitas…");
        input.setHintTextColor(MUTED);
        input.setTextColor(TXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setBackground(round(CARD, STROKE, 26));
        input.setPadding(dp(20), dp(14), dp(20), dp(14));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        // Envuelve en varias líneas sin perder la tecla "enviar" del teclado.
        input.setHorizontallyScrolling(false);
        input.setMaxLines(4);
        input.setMinHeight(dp(52));
        input.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        input.setOnEditorActionListener((v, a, e) -> {
            onSend();
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                updateSendIcon();
                refreshChips();
            }
        });

        send = new ImageView(this);
        GradientDrawable circle = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{USER_A, USER_B});
        circle.setShape(GradientDrawable.OVAL);
        send.setBackground(circle);
        send.setPadding(dp(14), dp(14), dp(14), dp(14));
        send.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (input.getText().toString().trim().isEmpty()) startVoice();
            else onSend();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(52), dp(52));
        sp.leftMargin = dp(8);
        send.setLayoutParams(sp);
        updateSendIcon();

        box.addView(input);
        box.addView(send);
        return box;
    }

    private void updateSendIcon() {
        boolean empty = input.getText().toString().trim().isEmpty();
        send.setImageResource(empty ? R.drawable.ic_mic : R.drawable.ic_send);
        send.setContentDescription(empty ? "Hablar" : "Enviar");
    }

    // ------------------------------------------------------------------ fondo del chat

    /**
     * Pinta el fondo elegido en la ventana (no en la vista): así llega hasta detrás de las barras del
     * sistema y no se deforma cuando el teclado encoge el contenido.
     */
    private void applyBackground() {
        Window w = getWindow();
        String bg = Store.prefs(this).getString("bg", "0");
        android.graphics.drawable.Drawable d = null;
        if ("image".equals(bg)) {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(new File(getFilesDir(), BG_FILE).getAbsolutePath());
            if (bmp != null) {
                d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                        new android.graphics.drawable.BitmapDrawable(getResources(), bmp),
                        new android.graphics.drawable.ColorDrawable(0x80000000)}); // velo para que el texto se lea
            }
        }
        if (d == null) {
            int i = 0;
            try {
                i = Integer.parseInt(bg);
            } catch (Exception ignored) {
            }
            if (i < 0 || i >= BG_COLORS.length) i = 0;
            d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, BG_COLORS[i]);
        }
        w.setBackgroundDrawable(d);
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(0x00000000);
    }

    /** Recorta la imagen elegida al tamaño exacto de la pantalla y la guarda como fondo. */
    private void importBackground(Uri uri) {
        new Thread(() -> {
            String err = null;
            try {
                android.graphics.Point size = new android.graphics.Point();
                getWindowManager().getDefaultDisplay().getRealSize(size);
                final int sw = Math.max(1, size.x), sh = Math.max(1, size.y);
                android.graphics.Bitmap src;
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    // ImageDecoder respeta la rotación EXIF de las fotos.
                    src = android.graphics.ImageDecoder.decodeBitmap(
                            android.graphics.ImageDecoder.createSource(getContentResolver(), uri), (dec, info, source) -> {
                                dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                                int iw = info.getSize().getWidth(), ih = info.getSize().getHeight();
                                float k = Math.max(sw / (float) iw, sh / (float) ih);
                                if (k < 1f) dec.setTargetSize(Math.max(1, Math.round(iw * k)), Math.max(1, Math.round(ih * k)));
                            });
                } else {
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        src = android.graphics.BitmapFactory.decodeStream(in);
                    }
                }
                if (src == null) throw new Exception("no es una imagen");
                float k = Math.max(sw / (float) src.getWidth(), sh / (float) src.getHeight());
                int cw = Math.min(src.getWidth(), Math.round(sw / k)), ch = Math.min(src.getHeight(), Math.round(sh / k));
                android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(src,
                        (src.getWidth() - cw) / 2, (src.getHeight() - ch) / 2, cw, ch);
                android.graphics.Bitmap out = android.graphics.Bitmap.createScaledBitmap(crop, sw, sh, true);
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(new File(getFilesDir(), BG_FILE))) {
                    out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fo);
                }
                Store.prefs(this).edit().putString("bg", "image").apply();
            } catch (Throwable t) {
                err = "No pude usar esa imagen: " + t.getMessage();
            }
            final String e = err;
            ui.post(() -> {
                if (e == null) applyBackground();
                toast(e == null ? "Fondo cambiado" : e);
            });
        }).start();
    }

    // ------------------------------------------------------------------ conversación

    private void greet() {
        if (!brainReady()) {
            message(Store.local(this)
                    ? "Hola, soy Dime. Para conversar sin internet necesito un modelo local: descárgalo o impórtalo "
                    + "desde el botón de ajustes arriba a la derecha. Mientras tanto puedes abrir apps escribiendo su nombre."
                    : "Hola, soy Dime. Para conversar necesito una API key de Anthropic o un modelo local: toca el botón de "
                    + "ajustes arriba a la derecha. Mientras tanto puedes abrir apps escribiendo su nombre.", KIND_BOT, false, false);
            return;
        }
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String hi = h < 5 ? "Buenas noches" : h < 12 ? "Buenos días" : h < 19 ? "Buenas tardes" : "Buenas noches";
        message(hi + ". ¿Qué necesitas?", KIND_BOT, false, false);
    }

    /** Hay con qué conversar: modelo local listo, o API key en modo nube. */
    private boolean brainReady() {
        return Store.local(this) ? LocalModels.active(this) != null : !Store.key(this).isEmpty();
    }

    private void onSend() {
        submit(input.getText().toString());
    }

    private void submit(String raw) {
        if (busy) return;
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return;
        if (!brainReady()) {
            // Sin cerebro aún sirve como lanzador: si el texto es una app inequívoca, se abre.
            Apps.App a = Apps.best(Apps.search(text, 6));
            if (a != null && Apps.launch(this, a)) {
                input.setText("");
                return;
            }
            openSettings();
            return;
        }
        input.setText("");
        message(text, KIND_USER, true, true);
        try {
            history.put(new JSONObject().put("role", "user").put("content", text));
        } catch (Exception ignored) {
        }
        lastActivity = System.currentTimeMillis();
        setBusy(true);
        showTyping();
        io.execute(() -> brain.send(history, new Brain.Ui() {
            @Override
            public void onReply(String reply) {
                ui.post(() -> deliver(reply, KIND_BOT));
            }

            @Override
            public void onError(String message) {
                ui.post(() -> deliver(message, KIND_ERROR));
            }

            @Override
            public void onStatus(String status) {
                ui.post(() -> {
                    if (typingStatus != null) {
                        typingStatus.setText(status);
                        typingStatus.setVisibility(View.VISIBLE);
                    }
                });
            }
        }));
    }

    private void deliver(String text, int kind) {
        hideTyping();
        message(text, kind, true, true);
        lastActivity = System.currentTimeMillis();
        setBusy(false);
    }

    private void setBusy(boolean b) {
        busy = b;
        send.setEnabled(!b);
        send.setAlpha(b ? 0.4f : 1f);
    }

    /** Diálogo del sistema para un permiso; si Android ya no lo muestra, abre la ficha de permisos de Dime. */
    private void askPermission(String perm) {
        if (checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        String flag = "asked_" + perm;
        boolean askedBefore = Store.prefs(this).getBoolean(flag, false);
        if (askedBefore && !shouldShowRequestPermissionRationale(perm)) {
            // Denegado de forma permanente: solo se puede activar desde los ajustes de la app.
            toast("Actívalo en Permisos");
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        Store.prefs(this).edit().putBoolean(flag, true).apply();
        requestPermissions(new String[]{perm}, 21);
    }

    private void newConversation() {
        if (busy) {
            toast("Espera a que termine de responder");
            return;
        }
        clearHistory();
        column.removeAllViews();
        log = new JSONArray();
        Store.saveArray(this, LOG_FILE, log);
        greet();
    }

    private void clearHistory() {
        while (history.length() > 0) history.remove(0);
        io.execute(() -> LocalBrain.reset(getApplicationContext()));
    }

    // ------------------------------------------------------------------ mensajes

    private void message(String text, int kind, boolean animate, boolean persist) {
        boolean user = kind == KIND_USER;
        TextView tv = new TextView(this);
        tv.setText(user ? text : markdown(text));
        tv.setTextColor(kind == KIND_ERROR ? ERR : TXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setLineSpacing(0, 1.15f);
        tv.setPadding(dp(16), dp(11), dp(16), dp(11));
        tv.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82f));
        tv.setBackground(bubbleBg(kind));
        tv.setOnLongClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Dime", text));
            toast("Copiado");
            return true;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = user ? Gravity.END : Gravity.START;
        lp.topMargin = dp(8);
        tv.setLayoutParams(lp);
        column.addView(tv);
        if (animate) {
            tv.setAlpha(0f);
            tv.setTranslationY(dp(10));
            tv.animate().alpha(1f).translationY(0).setDuration(180).start();
        }
        scrollDown();
        if (persist) {
            try {
                log.put(new JSONObject().put("t", text).put("k", kind));
                while (log.length() > LOG_MAX) log.remove(0);
                Store.saveArray(this, LOG_FILE, log);
            } catch (Exception ignored) {
            }
        }
    }

    private GradientDrawable bubbleBg(int kind) {
        float r = dp(20), tail = dp(6);
        GradientDrawable g;
        if (kind == KIND_USER) {
            g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{USER_A, USER_B});
            g.setCornerRadii(new float[]{r, r, r, r, tail, tail, r, r});
        } else {
            g = new GradientDrawable();
            g.setColor(CARD);
            g.setStroke(dp(1), kind == KIND_ERROR ? 0x55FF8E8E : STROKE);
            g.setCornerRadii(new float[]{r, r, r, r, r, r, tail, tail});
        }
        return g;
    }

    /** Markdown mínimo: **negrita**, `código`, viñetas y títulos. */
    private static CharSequence markdown(String src) {
        String s = src.replaceAll("(?m)^\\s*[-*]\\s+", "• ").replaceAll("(?m)^#+\\s+(.*)$", "**$1**");
        SpannableStringBuilder out = new SpannableStringBuilder();
        Matcher m = MD.matcher(s);
        int last = 0;
        while (m.find()) {
            out.append(s, last, m.start());
            int st = out.length();
            if (m.group(1) != null) {
                out.append(m.group(1));
                out.setSpan(new StyleSpan(Typeface.BOLD), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                out.append(m.group(2));
                out.setSpan(new TypefaceSpan("monospace"), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            last = m.end();
        }
        out.append(s, last, s.length());
        return out;
    }

    private void divider(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setGravity(Gravity.CENTER);
        tv.setAlpha(0.7f);
        tv.setPadding(0, dp(16), 0, dp(6));
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(tv);
        scrollDown();
    }

    private void dimAll() {
        for (int i = 0; i < column.getChildCount(); i++) column.getChildAt(i).setAlpha(0.45f);
    }

    /** Muestra atenuada la conversación anterior (solo visual: el modelo ya no la recuerda). */
    private void restoreLog() {
        log = Store.loadArray(this, LOG_FILE);
        if (log.length() == 0) return;
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.optJSONObject(i);
            if (o != null) message(o.optString("t"), o.optInt("k"), false, false);
        }
        dimAll();
        divider("conversación anterior");
    }

    private void showTyping() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(bubbleBg(KIND_BOT));
        for (int i = 0; i < 3; i++) {
            View dot = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(MUTED);
            dot.setBackground(d);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
            dl.rightMargin = dp(5);
            dot.setLayoutParams(dl);
            row.addView(dot);
            ObjectAnimator a = ObjectAnimator.ofFloat(dot, "alpha", 0.25f, 1f);
            a.setDuration(450);
            a.setStartDelay(i * 150L);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.start();
            dotAnims.add(a);
        }
        typingStatus = new TextView(this);
        typingStatus.setTextColor(MUTED);
        typingStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        typingStatus.setPadding(dp(6), 0, 0, 0);
        typingStatus.setVisibility(View.GONE);
        row.addView(typingStatus);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.START;
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        column.addView(row);
        typing = row;
        scrollDown();
    }

    private void hideTyping() {
        for (ObjectAnimator a : dotAnims) a.cancel();
        dotAnims.clear();
        if (typing != null) column.removeView(typing);
        typing = null;
        typingStatus = null;
    }

    private void scrollDown() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    // ------------------------------------------------------------------ chips (atajos sin pasar por la IA)

    /** Caja vacía: apps frecuentes y notificaciones. Escribiendo: apps que coinciden, para abrir al instante. */
    private void refreshChips() {
        if (chips == null) return;
        chips.removeAllViews();
        String q = input.getText().toString().trim();
        if (q.isEmpty()) {
            for (Apps.App a : Apps.top(this, 5)) chips.addView(appChip(a));
            int n = NotifListener.count();
            String label = n > 0 ? n + (n == 1 ? " notificación" : " notificaciones") : "Notificaciones";
            chips.addView(chip(null, R.drawable.ic_bell, label, v -> submit("¿Qué notificaciones tengo?")));
        } else {
            List<Apps.App> found = Apps.search(q, 5);
            if (found.isEmpty() && q.contains(" ")) {
                String lastWord = q.substring(q.lastIndexOf(' ') + 1);
                if (lastWord.length() >= 3) found = Apps.search(lastWord, 5);
            }
            for (Apps.App a : found) chips.addView(appChip(a));
        }
        chipScroll.setVisibility(chips.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        chipScroll.scrollTo(0, 0);
    }

    private View appChip(Apps.App a) {
        return chip(a, 0, a.label, v -> {
            if (Apps.launch(this, a)) input.setText("");
            else toast("No pude abrir " + a.label);
        });
    }

    private View chip(Apps.App app, int iconRes, String label, View.OnClickListener l) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(10), dp(8), dp(14), dp(8));
        c.setBackground(round(CARD, STROKE, 20));
        ImageView iv = new ImageView(this);
        if (app != null) {
            iv.setImageDrawable(Apps.icon(this, app));
        } else {
            iv.setImageResource(iconRes);
            iv.setColorFilter(ACCENT);
        }
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(24), dp(24));
        il.rightMargin = dp(8);
        iv.setLayoutParams(il);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(TXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setMaxWidth(dp(150));
        c.addView(iv);
        c.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        c.setLayoutParams(lp);
        c.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            l.onClick(v);
        });
        return c;
    }

    // ------------------------------------------------------------------ cajón de apps

    private void openDrawer() {
        final Dialog d = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        drawer = d;
        final List<Apps.App> shown = new ArrayList<>(Apps.all());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG_TOP, BG_BOTTOM}));

        final EditText search = new EditText(this);
        search.setHint("Buscar entre " + shown.size() + " apps…");
        search.setHintTextColor(MUTED);
        search.setTextColor(TXT);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setBackground(round(CARD, STROKE, 26));
        search.setPadding(dp(20), dp(14), dp(20), dp(14));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.setMargins(dp(14), dp(14), dp(14), dp(8));
        search.setLayoutParams(sl);
        root.addView(search);

        final GridView grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setVerticalSpacing(dp(6));
        grid.setPadding(dp(8), dp(4), dp(8), dp(16));
        grid.setClipToPadding(false);
        grid.setVerticalScrollBarEnabled(false);
        grid.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View cv, ViewGroup parent) {
                LinearLayout cell = (LinearLayout) cv;
                if (cell == null) {
                    cell = new LinearLayout(MainActivity.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(dp(4), dp(10), dp(4), dp(8));
                    ImageView iv = new ImageView(MainActivity.this);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
                    TextView tv = new TextView(MainActivity.this);
                    tv.setTextColor(TXT);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setGravity(Gravity.CENTER);
                    tv.setLines(2);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setPadding(0, dp(6), 0, 0);
                    cell.addView(iv);
                    cell.addView(tv);
                }
                Apps.App a = shown.get(i);
                ((ImageView) cell.getChildAt(0)).setImageDrawable(Apps.icon(MainActivity.this, a));
                ((TextView) cell.getChildAt(1)).setText(a.label);
                return cell;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, i, id) -> {
            if (Apps.launch(this, shown.get(i))) d.dismiss();
            else toast("No pude abrir " + shown.get(i).label);
        });
        // Pulsación larga: ficha de la app en Ajustes (desinstalar, permisos…).
        grid.setOnItemLongClickListener((p, v, i, id) -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + shown.get(i).pkg)));
            } catch (Exception ignored) {
            }
            return true;
        });
        root.addView(grid);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim();
                shown.clear();
                shown.addAll(q.isEmpty() ? Apps.all() : Apps.search(q, 60));
                adapter.notifyDataSetChanged();
            }
        });
        search.setOnEditorActionListener((v, a, e) -> {
            if (!shown.isEmpty() && Apps.launch(this, shown.get(0))) d.dismiss();
            return true;
        });

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(BG_TOP);
            w.setNavigationBarColor(BG_BOTTOM);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            w.setWindowAnimations(android.R.style.Animation_InputMethod); // entra deslizando desde abajo
        }
        d.show();
    }

    // ------------------------------------------------------------------ voz

    private void startVoice() {
        if (busy) return;
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Dime…");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("Este teléfono no tiene dictado por voz disponible");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_BG && res == RESULT_OK && data != null && data.getData() != null) {
            importBackground(data.getData());
            return;
        }
        if (req == REQ_IMPORT && res == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            toast("Importando modelo…");
            new Thread(() -> {
                String err = LocalModels.importFile(getApplicationContext(), uri);
                ui.post(() -> toast(err == null ? "Modelo importado y listo" : err));
            }).start();
            return;
        }
        if (req != REQ_VOICE || res != RESULT_OK || data == null) return;
        ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (r != null && !r.isEmpty()) submit(r.get(0));
    }

    // ------------------------------------------------------------------ ajustes

    private void openSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(16), dp(24), dp(8));

        SharedPreferences p = Store.prefs(this);

        TextView lblBg = label("Fondo del chat");
        final String bgAtOpen = p.getString("bg", "0");
        final boolean bgIsImage = "image".equals(bgAtOpen);
        final Spinner bgPick = new Spinner(this);
        String[] bgItems = new String[BG_NAMES.length + (bgIsImage ? 1 : 0)];
        System.arraycopy(BG_NAMES, 0, bgItems, 0, BG_NAMES.length);
        if (bgIsImage) bgItems[BG_NAMES.length] = "Mi imagen";
        bgPick.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, bgItems));
        int bgCur = 0;
        try {
            bgCur = bgIsImage ? BG_NAMES.length : Integer.parseInt(p.getString("bg", "0"));
        } catch (Exception ignored) {
        }
        bgPick.setSelection(Math.max(0, Math.min(bgItems.length - 1, bgCur)));
        Button bgImage = new Button(this);
        bgImage.setAllCaps(false);
        bgImage.setText("Elegir imagen de la galería");
        bgImage.setOnClickListener(v -> {
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_BG);
            } catch (Exception e) {
                toast("No hay selector de imágenes disponible");
            }
        });

        TextView lblEngine = label("Cerebro");
        final Spinner engine = new Spinner(this);
        engine.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Nube (API de Anthropic)", "Local (en este teléfono, sin internet)"}));
        engine.setSelection(Store.local(this) ? 1 : 0);

        TextView lblLocal = label("Modelos locales");
        final TextView localStatus = new TextView(this);
        localStatus.setTextColor(TXT);
        localStatus.setPadding(0, 0, 0, dp(6));
        final LinearLayout localBox = new LinearLayout(this);
        localBox.setOrientation(LinearLayout.VERTICAL);

        TextView lblKey = label("API key de Anthropic");
        final EditText key = new EditText(this);
        key.setText(p.getString("api_key", ""));
        key.setHint("sk-ant-…");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);

        TextView lblModel = label("Modelo de la nube");
        final Spinner model = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Store.MODELS);
        model.setAdapter(ad);
        String cur = Store.model(this);
        for (int i = 0; i < Store.MODELS.length; i++) if (Store.MODELS[i].equals(cur)) model.setSelection(i);

        Button perms = new Button(this);
        perms.setText(NotifListener.enabled(this) ? "Notificaciones: permitido ✓" : "Permitir leer notificaciones");
        perms.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });

        Button contacts = new Button(this);
        boolean hasContacts = checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        contacts.setText(hasContacts ? "Contactos: permitido ✓" : "Permitir contactos (para llamar por nombre)");
        contacts.setOnClickListener(v -> askPermission(android.Manifest.permission.READ_CONTACTS));

        Button home = new Button(this);
        home.setText("Fijar Dime como pantalla de inicio");
        home.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });

        Button system = new Button(this);
        system.setText("Ajustes del teléfono");
        system.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_SETTINGS)));

        box.addView(lblBg);
        box.addView(bgPick);
        box.addView(bgImage);
        box.addView(lblEngine);
        box.addView(engine);
        box.addView(lblLocal);
        box.addView(localStatus);
        box.addView(localBox);
        box.addView(lblKey);
        box.addView(key);
        box.addView(lblModel);
        box.addView(model);
        box.addView(spacer());
        box.addView(perms);
        box.addView(contacts);
        box.addView(home);
        box.addView(system);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Ajustes de Dime")
                .setView(sv)
                .setPositiveButton("Guardar", (d, w) -> {
                    p.edit()
                            .putString("api_key", key.getText().toString().trim())
                            .putString("model", Store.MODELS[model.getSelectedItemPosition()])
                            .putString("engine", new String[]{"cloud", "local"}[engine.getSelectedItemPosition()])
                            .apply();
                    // Fondo: un predefinido reemplaza al actual, salvo que se haya quedado en "Mi imagen"
                    // o que se acabe de elegir una imagen con este diálogo abierto.
                    int pick = bgPick.getSelectedItemPosition();
                    if (pick < BG_NAMES.length && p.getString("bg", "0").equals(bgAtOpen)) {
                        p.edit().putString("bg", String.valueOf(pick)).apply();
                    }
                    applyBackground();
                })
                .setNegativeButton("Cancelar", null)
                .create();

        // La sección local se refresca sola mientras el diálogo está abierto (avance de descarga).
        final String[] shownSig = {null};
        settingsRefresh = new Runnable() {
            @Override
            public void run() {
                String dl = LocalModels.pollDownload(MainActivity.this);
                String imp = LocalModels.importing;
                File act = LocalModels.active(MainActivity.this);
                localStatus.setText(imp != null ? imp : dl != null ? dl
                        : act != null ? "En uso: " + LocalModels.label(act.getName()) + " (" + LocalModels.gb(act.length()) + ")"
                        : "Ninguno todavía. Descarga uno (por wifi) o importa un archivo .litertlm.");
                String sig = LocalModels.ready(MainActivity.this) + "|" + LocalModels.downloadingFile(MainActivity.this)
                        + "|" + (act == null ? "" : act.getName());
                if (!sig.equals(shownSig[0])) {
                    shownSig[0] = sig;
                    fillLocalBox(localBox);
                }
                ui.postDelayed(this, 1000);
            }
        };
        dlg.setOnDismissListener(d -> {
            ui.removeCallbacks(settingsRefresh);
            settingsRefresh = null;
        });
        dlg.show();
        settingsRefresh.run();
    }

    /** Un botón por modelo: descargar, cancelar, usar o (pulsación larga) borrar. */
    private void fillLocalBox(LinearLayout box) {
        box.removeAllViews();
        List<File> ready = LocalModels.ready(this);
        File act = LocalModels.active(this);
        String downloading = LocalModels.downloadingFile(this);
        List<String> listed = new ArrayList<>();
        for (int i = 0; i < LocalModels.CATALOG.length; i++) {
            final int idx = i;
            final String[] m = LocalModels.CATALOG[i];
            listed.add(m[1]);
            File have = null;
            for (File f : ready) if (f.getName().equals(m[1])) have = f;
            Button b = new Button(this);
            b.setAllCaps(false);
            if (have != null) {
                modelButton(b, have, act);
            } else if (m[1].equals(downloading)) {
                b.setText("Cancelar descarga de " + m[0]);
                b.setOnClickListener(v -> LocalModels.cancelDownload(this));
            } else {
                b.setText("Descargar " + m[0] + " · " + m[3]);
                b.setEnabled(downloading.isEmpty());
                b.setOnClickListener(v -> {
                    String err = LocalModels.startDownload(this, idx);
                    toast(err == null ? "Descarga iniciada; sigue aunque cierres Dime" : err);
                });
            }
            box.addView(b);
        }
        for (File f : ready) {
            if (listed.contains(f.getName())) continue;
            Button b = new Button(this);
            b.setAllCaps(false);
            modelButton(b, f, act);
            box.addView(b);
        }
        Button imp = new Button(this);
        imp.setAllCaps(false);
        imp.setText("Importar archivo .litertlm");
        imp.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                startActivityForResult(i, REQ_IMPORT);
            } catch (Exception e) {
                toast("No hay selector de archivos disponible");
            }
        });
        box.addView(imp);
    }

    private void modelButton(Button b, final File f, File act) {
        final String name = LocalModels.label(f.getName());
        boolean inUse = act != null && act.getName().equals(f.getName());
        b.setText(inUse ? "● " + name + " (en uso)" : "Usar " + name);
        b.setOnClickListener(v -> {
            LocalModels.use(this, f.getName());
            io.execute(LocalBrain::release); // el siguiente mensaje carga el elegido
        });
        b.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setMessage("¿Borrar " + name + " (" + LocalModels.gb(f.length()) + ") del teléfono?")
                    .setPositiveButton("Borrar", (d, w) -> io.execute(() -> {
                        LocalBrain.release();
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }))
                    .setNegativeButton("Cancelar", null)
                    .show();
            return true;
        });
    }

    // ------------------------------------------------------------------ utilidades

    private ImageView iconBtn(int res, String desc, View.OnClickListener l) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(res);
        iv.setColorFilter(MUTED);
        iv.setPadding(dp(11), dp(11), dp(11), dp(11));
        iv.setContentDescription(desc);
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) {
            iv.setBackgroundResource(tv.resourceId);
        }
        iv.setOnClickListener(l);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        return iv;
    }

    private GradientDrawable round(int fill, int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private TextView label(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setPadding(0, dp(12), 0, dp(4));
        tv.setTextColor(MUTED);
        return tv;
    }

    private View spacer() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));
        return v;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
