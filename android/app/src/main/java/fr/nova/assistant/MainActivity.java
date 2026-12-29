package fr.nova.assistant;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Affiche la page NOVA embarquée et lui fournit la voix et les commandes de la tablette. */
public class MainActivity extends Activity implements Speech.Listener {
    // Domaine réservé par Google aux contenus embarqués : rien n'y est chargé depuis le réseau.
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/index.html";

    private WebView web;
    private Speech speech;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private Runnable pendingSpeech;
    private boolean resumed;
    private boolean listenOnResume;

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);

        speech = new Speech(this, this);
        tts = new TextToSpeech(this, this::onTtsReady);

        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.background));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "NovaNative");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, granted(Manifest.permission.ACCESS_COARSE_LOCATION), false);
            }
        });

        FrameLayout root = new FrameLayout(this);
        root.addView(web);
        // Plein écran : la barre de commande doit remonter au-dessus du clavier.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(0, 0, 0, insets.getInsets(WindowInsets.Type.ime()).bottom);
            return insets;
        });
        setContentView(root);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) {
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsets.Type.systemBars());
        }

        if (state == null && !granted(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
        web.loadUrl(HOME);
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        NovaAccessibilityService.setNovaVisible(true);
        emit("resume", null);
        if (listenOnResume) {
            listenOnResume = false;
            if (granted(Manifest.permission.RECORD_AUDIO)) speech.start();
            else onEnd("not-allowed");
        }
    }

    @Override protected void onPause() {
        resumed = false;
        speech.cancel();
        super.onPause();
    }

    @Override protected void onStop() {
        NovaAccessibilityService.setNovaVisible(false);
        super.onStop();
    }

    @Override protected void onDestroy() {
        speech.destroy();
        tts.shutdown();
        web.destroy();
        super.onDestroy();
    }

    /** Transmet un événement à native.js. */
    private void emit(String type, Object value) {
        String json = value == null ? "null" : value instanceof String ? JSONObject.quote((String) value) : value.toString();
        runOnUiThread(() -> {
            if (!isDestroyed()) web.evaluateJavascript("window.novaEvent&&novaEvent('" + type + "'," + json + ")", null);
        });
    }

    // ---- Écoute ----

    @Override public void onListening() { emit("recStart", null); }

    @Override public void onText(String text, boolean isFinal) {
        try {
            emit("recText", new JSONObject().put("text", text).put("final", isFinal));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public void onEnd(String error) { emit("recEnd", error); }

    private void listen() {
        if (!resumed) {
            listenOnResume = true;
        } else if (!granted(Manifest.permission.RECORD_AUDIO)) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                listenOnResume = true;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            } else {
                onEnd("not-allowed");
            }
        } else {
            speech.start();
        }
    }

    // ---- Voix ----

    private void onTtsReady(int status) {
        if (status != TextToSpeech.SUCCESS || isDestroyed()) return;
        tts.setLanguage(Locale.FRANCE);
        tts.setPitch(.95f);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { emit("ttsStart", id); }
            @Override public void onRangeStart(String id, int start, int end, int frame) { emit("ttsWord", id); }
            @Override public void onDone(String id) { emit("ttsEnd", id); }
            @Override public void onStop(String id, boolean interrupted) { emit("ttsEnd", id); }
            @Override public void onError(String id) { emit("ttsEnd", id); }
        });
        ttsReady = true;
        emit("voices", null);
        if (pendingSpeech != null) pendingSpeech.run();
        pendingSpeech = null;
    }

    private void speak(String id, String text, float rate, String voice) {
        if (!ttsReady) {
            pendingSpeech = () -> speak(id, text, rate, voice);
            return;
        }
        tts.setLanguage(Locale.FRANCE);
        Set<Voice> voices = tts.getVoices();
        if (voices != null) for (Voice v : voices) if (v.getName().equals(voice)) tts.setVoice(v);
        tts.setSpeechRate(rate);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) emit("ttsEnd", id);
    }

    // ---- Page ----

    private void openExternally(Uri uri) {
        String scheme = uri.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme)) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            emit("say", "Aucun navigateur n'est installé.");
        }
    }

    private final class Client extends WebViewClient {
        /** Aucun site externe ne s'ouvre ici : il aurait accès aux commandes de la tablette. */
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (HOST.equals(request.getUrl().getHost())) return false;
            openExternally(request.getUrl());
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (!HOST.equals(url.getHost())) return null;
            String name = url.getLastPathSegment();
            try (InputStream in = getAssets().open(name == null ? "" : name)) {
                byte[] data = readAll(in);
                if (name.equals("index.html")) {
                    data = new String(data, StandardCharsets.UTF_8)
                            .replaceFirst("<head>", "<head><script src=\"native.js\"></script>").getBytes(StandardCharsets.UTF_8);
                }
                String type = name.endsWith(".html") ? "text/html" : name.endsWith(".js") ? "text/javascript"
                        : name.endsWith(".png") ? "image/png" : "application/manifest+json";
                return new WebResourceResponse(type, name.endsWith(".png") ? null : "utf-8", new ByteArrayInputStream(data));
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
            }
        }
    }

    /** InputStream.readAllBytes n'existe qu'à partir d'Android 13. */
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Méthodes visibles depuis la page, appelées hors du thread principal. */
    private final class Bridge {
        private final TabletController controller = new TabletController(MainActivity.this, text -> emit("say", text));

        @JavascriptInterface public String command(String phrase) { return controller.handle(phrase); }
        @JavascriptInterface public String routines() { return new JSONObject(controller.routines().all()).toString(); }
        @JavascriptInterface public String saveRoutine(String name, String actions) { return controller.routines().save(name, actions).text; }
        @JavascriptInterface public String deleteRoutine(String name) { return controller.routines().delete(name).text; }
        @JavascriptInterface public void startListening() { runOnUiThread(MainActivity.this::listen); }
        @JavascriptInterface public void stopListening() { runOnUiThread(() -> { listenOnResume = false; speech.stop(); }); }
        @JavascriptInterface public void cancelListening() { runOnUiThread(() -> { listenOnResume = false; speech.cancel(); }); }

        @JavascriptInterface public void speak(String id, String text, float rate, String voice) {
            runOnUiThread(() -> MainActivity.this.speak(id, text, rate, voice));
        }

        @JavascriptInterface public void stopSpeaking() {
            runOnUiThread(() -> { pendingSpeech = null; if (ttsReady) tts.stop(); });
        }

        @JavascriptInterface public String voices() {
            JSONArray names = new JSONArray();
            if (!ttsReady) return names.toString();
            // La page prend la première voix par défaut : c'est donc celle réglée sur la tablette.
            Voice preferred = tts.getVoice();
            if (preferred != null) names.put(preferred.getName());
            Set<Voice> all = tts.getVoices();
            if (all != null) for (Voice v : all) {
                if (v.getLocale().getLanguage().equals("fr") && !v.equals(preferred)
                        && !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) names.put(v.getName());
            }
            return names.toString();
        }

        /** Phrase dictée au bouton flottant, à traiter par la page ("" si aucune). */
        @JavascriptInterface public String takePhrase() {
            String phrase = NovaAccessibilityService.pendingPhrase;
            NovaAccessibilityService.pendingPhrase = null;
            return phrase == null ? "" : phrase;
        }

        @JavascriptInterface public boolean allowed(String what) {
            switch (what) {
                case "navigation": return NovaAccessibilityService.instance != null;
                case "brightness": return Settings.System.canWrite(MainActivity.this);
                default: return granted(Manifest.permission.RECORD_AUDIO);
            }
        }

        @JavascriptInterface public void openPermission(String what) {
            Intent intent;
            switch (what) {
                case "navigation": intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS); break;
                case "brightness": intent = TabletController.writeSettingsIntent(MainActivity.this); break;
                default: intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            }
            startActivity(intent);
        }
    }
}
