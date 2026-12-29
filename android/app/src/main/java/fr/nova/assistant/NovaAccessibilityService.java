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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Navigation dans les autres applications, et bouton micro flottant affiché hors de NOVA. */
public class NovaAccessibilityService extends AccessibilityService implements Speech.Listener {
    private static final int MAX_READ = 1200;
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
    private NumbersView numbers;
    private final List<AccessibilityNodeInfo> numbered = new ArrayList<>();
    private final Runnable hideNumbers = this::hideNumbers;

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
        controller = new TabletController(this, this::say);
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
        if (windows != null) hideNumbers();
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
        if (novaVisible) {
            speech.cancel();
            hideNumbers();
        }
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
        if (tts == null) return;
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    // ---- Commandes de navigation ----

    Reply perform(CommandParser.Command c) {
        switch (c.kind) {
            case HOME: return global(GLOBAL_ACTION_HOME, "Accueil.");
            case BACK: return global(GLOBAL_ACTION_BACK, "Retour.");
            case RECENTS: return global(GLOBAL_ACTION_RECENTS, "Applications récentes.");
            case NOTIFICATIONS: return global(GLOBAL_ACTION_NOTIFICATIONS, "Voici vos notifications.");
            case CLOSE_NOTIFICATIONS: return global(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE, "Fermé.");
            case QUICK_SETTINGS: return global(GLOBAL_ACTION_QUICK_SETTINGS, "Réglages rapides.");
            case LOCK: return global(GLOBAL_ACTION_LOCK_SCREEN, "Tablette verrouillée.");
            case SCREENSHOT: return global(GLOBAL_ACTION_TAKE_SCREENSHOT, "Capture demandée.");
            case SCROLL_DOWN: return swipe(.5f, .7f, .5f, .3f);
            case SCROLL_UP: return swipe(.5f, .3f, .5f, .7f);
            case SWIPE_LEFT: return swipe(.8f, .5f, .2f, .5f);
            case SWIPE_RIGHT: return swipe(.2f, .5f, .8f, .5f);
            case SPLIT_SCREEN: return global(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN, "Écran partagé.");
            case CLICK: return click(c.text, false);
            case LONG_CLICK: return click(c.text, true);
            case SHOW_NUMBERS: return showNumbers();
            case HIDE_NUMBERS: hideNumbers(); return Reply.ok("Numéros masqués.");
            case READ_SCREEN: return readScreen();
            case CLEAR_TEXT: return setText("", false);
            case ENTER: return enter();
            case WRITE: return setText(c.text, true);
            default: return Reply.fail("Commande non reconnue.");
        }
    }

    private Reply global(int action, String reply) {
        return performGlobalAction(action) ? Reply.ok(reply) : Reply.fail("La tablette a refusé cette action.");
    }

    private Reply swipe(float x1, float y1, float x2, float y2) {
        DisplayMetrics d = getResources().getDisplayMetrics();
        Path path = new Path();
        path.moveTo(d.widthPixels * x1, d.heightPixels * y1);
        path.lineTo(d.widthPixels * x2, d.heightPixels * y2);
        return gesture(path, 300) ? Reply.ok("Voilà.") : Reply.fail("Je n'ai pas pu faire défiler l'écran.");
    }

    private boolean gesture(Path path, long duration) {
        return dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build(), null, null);
    }

    private Reply click(String wanted, boolean hold) {
        int number = CommandParser.spokenNumber(wanted);
        if (numbers != null && number >= 1 && number <= numbered.size()) {
            AccessibilityNodeInfo node = numbered.get(number - 1);
            hideNumbers();
            // L'écran a pu changer depuis l'affichage des numéros.
            if (!node.refresh() || !node.isVisibleToUser()) return Reply.fail("L'écran a changé. Redemandez les numéros.");
            return press(node, String.valueOf(number), hold);
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return Reply.fail("Je ne peux pas lire cet écran.");
        List<AccessibilityNodeInfo> exact = new ArrayList<>();
        List<AccessibilityNodeInfo> partial = new ArrayList<>();
        collect(root, wanted, exact, partial);
        List<AccessibilityNodeInfo> found = exact.isEmpty() ? partial : exact;
        if (found.isEmpty()) return Reply.fail("Je ne vois pas « " + wanted + " » à l'écran. Dites « affiche les numéros » pour choisir.");
        // Jamais de choix au hasard : un mauvais appui peut envoyer ou supprimer quelque chose.
        if (found.size() > 1) return Reply.fail("Je vois plusieurs éléments « " + wanted + " ». Dites « affiche les numéros » pour choisir.");
        return press(found.get(0), wanted, hold);
    }

    private Reply press(AccessibilityNodeInfo node, String name, boolean hold) {
        boolean done = hold ? node.isLongClickable() && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                : node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (!done) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                Path tap = new Path();
                tap.moveTo(r.exactCenterX(), r.exactCenterY());
                done = gesture(tap, hold ? 900 : 50);
            }
        }
        return done ? Reply.ok("C'est fait.") : Reply.fail("Je n'ai pas pu appuyer sur « " + name + " ».");
    }

    // ---- Numéros ----

    private Reply showNumbers() {
        if (novaVisible) return Reply.fail("Ouvrez d'abord une autre application, puis utilisez le bouton N.");
        hideNumbers();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return Reply.fail("Je ne peux pas lire cet écran.");
        List<Rect> places = new ArrayList<>();
        findTargets(root, places);
        if (places.isEmpty()) return Reply.fail("Je ne vois aucun élément à toucher ici.");
        numbers = new NumbersView(this, places);
        // Purement visuel : les touches traversent les étiquettes.
        WindowManager.LayoutParams full = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        windows.addView(numbers, full);
        main.postDelayed(hideNumbers, 30000);
        return Reply.ok("Dites « numéro » suivi du chiffre.");
    }

    private void findTargets(AccessibilityNodeInfo node, List<Rect> places) {
        if (node == null || places.size() >= 99) return;
        if (node.isVisibleToUser() && node.isEnabled() && (node.isClickable() || node.isEditable())) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty() && !places.contains(r)) {
                places.add(r);
                numbered.add(node);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) findTargets(node.getChild(i), places);
    }

    private void hideNumbers() {
        main.removeCallbacks(hideNumbers);
        if (numbers != null) windows.removeView(numbers);
        numbers = null;
        numbered.clear();
    }

    // ---- Lecture ----

    private Reply readScreen() {
        if (novaVisible) return Reply.fail("Ouvrez d'abord une autre application, puis utilisez le bouton N.");
        AccessibilityNodeInfo root = getRootInActiveWindow();
        Set<String> texts = new LinkedHashSet<>();
        readTexts(root, texts);
        String all = String.join(". ", texts);
        if (all.isEmpty()) return Reply.fail("Je ne trouve aucun texte lisible ici.");
        return Reply.ok(all.length() > MAX_READ ? all.substring(0, MAX_READ) + "… Dites « descends » pour la suite." : all);
    }

    private static void readTexts(AccessibilityNodeInfo node, Set<String> texts) {
        if (node == null || node.isPassword()) return;
        if (node.isVisibleToUser()) {
            CharSequence text = node.getText() != null && node.getText().length() > 0 ? node.getText() : node.getContentDescription();
            if (text != null && text.toString().trim().length() > 1) texts.add(text.toString().trim());
        }
        for (int i = 0; i < node.getChildCount(); i++) readTexts(node.getChild(i), texts);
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

    private Reply setText(String text, boolean append) {
        AccessibilityNodeInfo field = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (field == null || !field.isEditable()) return Reply.fail("Touchez d'abord la zone de texte, puis répétez.");
        if (field.isPassword()) return Reply.fail("Je n'écris pas dans les champs de mot de passe.");
        CharSequence before = !append || field.isShowingHintText() || field.getText() == null ? "" : field.getText();
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, before.length() == 0 ? text : before + " " + text);
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                ? Reply.ok(append ? "C'est écrit." : "Texte effacé.") : Reply.fail("Cette zone refuse le texte.");
    }

    private Reply enter() {
        AccessibilityNodeInfo field = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return field != null && field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())
                ? Reply.ok("Validé.") : Reply.fail("Je n'ai rien à valider ici.");
    }
}
