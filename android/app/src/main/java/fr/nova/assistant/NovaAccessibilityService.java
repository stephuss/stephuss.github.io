package fr.nova.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.Manifest;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Navigation dans les autres applications, et bouton micro flottant affiché hors de NOVA. */
public class NovaAccessibilityService extends AccessibilityService implements Speech.Listener {
    static volatile NovaAccessibilityService instance;
    /** Phrase à faire traiter par la page NOVA. En mémoire et non dans l'Intent : aucune autre appli ne peut en injecter. */
    static volatile String pendingPhrase;
    static volatile boolean novaVisible;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private WindowManager.LayoutParams position;
    private TextView button;
    private Speech speech;
    private TextToSpeech tts;
    private TabletController controller;

    @Override protected void onServiceConnected() {
        // Sans événements reçus, le cache du contenu des fenêtres n'est jamais rafraîchi : NOVA lirait un ancien écran.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setCacheEnabled(false);
        } else {
            // Android 12 ne permet pas de couper ce cache : les événements le tiennent à jour, NOVA ne les exploite pas.
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.eventTypes = AccessibilityEvent.TYPES_ALL_MASK;
                setServiceInfo(info);
            }
        }
        windows = getSystemService(WindowManager.class);
        controller = new TabletController(this);
        speech = new Speech(this, this);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) tts.setLanguage(Locale.FRANCE);
        });
        addButton();
        instance = this;
        updateButton();
    }

    @Override public boolean onUnbind(Intent intent) {
        release();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        release();
        super.onDestroy();
    }

    private void release() {
        if (instance == this) instance = null;
        if (button != null) windows.removeView(button);
        if (speech != null) speech.destroy();
        if (tts != null) tts.shutdown();
        button = null;
        speech = null;
        tts = null;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    // ---- Bouton flottant ----

    private void addButton() {
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(56 * density);
        button = new TextView(this);
        button.setText("N");
        button.setTextSize(24);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(getString(R.string.mic));
        paintButton(false);

        position = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        position.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        position.x = Math.round(8 * density);

        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        button.setOnClickListener(v -> toggleListening());
        button.setOnTouchListener(new android.view.View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean dragging;

            @Override public boolean onTouch(android.view.View v, MotionEvent e) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = position.x;
                        startY = position.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.hypot(dx, dy) > slop) dragging = true;
                        if (dragging) {
                            position.x = Math.max(0, startX - Math.round(dx)); // x est compté depuis le bord droit
                            position.y = startY + Math.round(dy);
                            windows.updateViewLayout(v, position);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragging) v.performClick();
                        return true;
                    default:
                        return true;
                }
            }
        });
        windows.addView(button, position);
    }

    private void paintButton(boolean listening) {
        if (button == null) return;
        int color = Color.parseColor(listening ? "#FF5A3C" : "#39E6FF");
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.parseColor("#E603202F"));
        circle.setStroke(Math.round(2 * getResources().getDisplayMetrics().density), color);
        button.setBackground(circle);
        button.setTextColor(color);
    }

    /** NOVA a son propre micro : le bouton n'apparaît que dans les autres applications. */
    static void setNovaVisible(boolean visible) {
        novaVisible = visible;
        NovaAccessibilityService service = instance;
        if (service != null) service.main.post(service::updateButton);
    }

    private void updateButton() {
        if (button == null) return;
        button.setVisibility(novaVisible ? android.view.View.GONE : android.view.View.VISIBLE);
        if (novaVisible) speech.cancel();
    }

    private void toggleListening() {
        if (speech.isActive()) {
            speech.stop();
            return;
        }
        // Le bouton reste visible sur l'écran verrouillé : personne ne doit pouvoir y piloter la tablette.
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            say("Déverrouillez d'abord la tablette.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            openNova();
            return;
        }
        tts.stop();
        speech.start();
    }

    @Override public void onListening() { paintButton(true); }

    @Override public void onText(String text, boolean isFinal) {
        if (!isFinal) return;
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        String reply = controller.handle(text);
        if (reply.isEmpty()) {
            pendingPhrase = text;
            openNova();
        } else {
            say(reply);
        }
    }

    @Override public void onEnd(String error) {
        paintButton(false);
        if ("not-allowed".equals(error)) say("Je n'ai pas accès au micro.");
        else if ("service-not-allowed".equals(error)) say("La reconnaissance vocale n'est pas disponible.");
        else if ("network".equals(error)) say("La reconnaissance vocale n'a pas de réseau.");
    }

    private void openNova() {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void say(String text) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    // ---- Commandes de navigation ----

    String perform(CommandParser.Command c) {
        switch (c.kind) {
            case HOME: return global(GLOBAL_ACTION_HOME, "Accueil.");
            case BACK: return global(GLOBAL_ACTION_BACK, "Retour.");
            case RECENTS: return global(GLOBAL_ACTION_RECENTS, "Applications récentes.");
            case NOTIFICATIONS: return global(GLOBAL_ACTION_NOTIFICATIONS, "Voici vos notifications.");
            case CLOSE_NOTIFICATIONS: return global(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE, "Fermé.");
            case QUICK_SETTINGS: return global(GLOBAL_ACTION_QUICK_SETTINGS, "Réglages rapides.");
            case LOCK: return global(GLOBAL_ACTION_LOCK_SCREEN, "Tablette verrouillée.");
            case SCREENSHOT: return global(GLOBAL_ACTION_TAKE_SCREENSHOT, "Capture demandée.");
            case SCROLL_DOWN: return swipe(.7f, .3f);
            case SCROLL_UP: return swipe(.3f, .7f);
            case CLICK: return click(c.text);
            case WRITE: return write(c.text);
            default: return "Commande non reconnue.";
        }
    }

    private String global(int action, String reply) {
        return performGlobalAction(action) ? reply : "La tablette a refusé cette action.";
    }

    private String swipe(float from, float to) {
        DisplayMetrics d = getResources().getDisplayMetrics();
        Path path = new Path();
        path.moveTo(d.widthPixels / 2f, d.heightPixels * from);
        path.lineTo(d.widthPixels / 2f, d.heightPixels * to);
        return gesture(path, 300) ? "Voilà." : "Je n'ai pas pu faire défiler l'écran.";
    }

    private boolean gesture(Path path, long duration) {
        return dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build(), null, null);
    }

    private String click(String wanted) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "Je ne peux pas lire cet écran.";
        List<AccessibilityNodeInfo> exact = new ArrayList<>();
        List<AccessibilityNodeInfo> partial = new ArrayList<>();
        collect(root, wanted, exact, partial);
        List<AccessibilityNodeInfo> found = exact.isEmpty() ? partial : exact;
        if (found.isEmpty()) return "Je ne vois pas « " + wanted + " » à l'écran.";
        // Jamais de choix au hasard : un mauvais appui peut envoyer ou supprimer quelque chose.
        if (found.size() > 1) return "Je vois plusieurs éléments « " + wanted + " ». Dites le libellé complet.";
        AccessibilityNodeInfo node = found.get(0);
        boolean done = node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (!done) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.isEmpty()) return "Je n'ai pas pu appuyer sur « " + wanted + " ».";
            Path tap = new Path();
            tap.moveTo(r.exactCenterX(), r.exactCenterY());
            done = gesture(tap, 50);
        }
        return done ? "C'est fait." : "Je n'ai pas pu appuyer sur « " + wanted + " ».";
    }

    private void collect(AccessibilityNodeInfo node, String wanted, List<AccessibilityNodeInfo> exact, List<AccessibilityNodeInfo> partial) {
        if (node == null) return;
        if (node.isVisibleToUser()) {
            int score = Math.max(score(wanted, node.getText()), score(wanted, node.getContentDescription()));
            if (score > 0) {
                AccessibilityNodeInfo target = clickable(node);
                List<AccessibilityNodeInfo> list = score == 3 ? exact : partial;
                if (!list.contains(target)) list.add(target);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), wanted, exact, partial);
    }

    private static int score(String wanted, CharSequence label) {
        return label == null ? 0 : CommandParser.match(wanted, label.toString());
    }

    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo node) {
        for (AccessibilityNodeInfo n = node; n != null; n = n.getParent()) if (n.isClickable()) return n;
        return node;
    }

    private String write(String text) {
        AccessibilityNodeInfo field = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (field == null || !field.isEditable()) return "Touchez d'abord la zone de texte, puis répétez.";
        if (field.isPassword()) return "Je n'écris pas dans les champs de mot de passe.";
        CharSequence before = field.isShowingHintText() || field.getText() == null ? "" : field.getText();
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, before.length() == 0 ? text : before + " " + text);
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ? "C'est écrit." : "Cette zone refuse le texte.";
    }
}
