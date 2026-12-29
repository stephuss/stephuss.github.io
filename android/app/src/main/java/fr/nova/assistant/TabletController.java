package fr.nova.assistant;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Calendar;
import java.util.List;
import java.util.function.Consumer;

/** Exécute les commandes tablette et renvoie la phrase à dire. */
final class TabletController {
    private static final String NO_CLOCK = "Aucune application d'horloge compatible n'est installée.";
    private static final String NO_CALENDAR = "Aucune application d'agenda n'est installée.";

    /** Commun à la page et au bouton flottant : « stop » arrête l'enchaînement d'où qu'il vienne. */
    private static final Handler STEPS = new Handler(Looper.getMainLooper());
    private static volatile String lastReply = "Je n'ai encore rien dit.";

    private final Context context;
    private final Routines routines;
    private final Consumer<String> say;
    private final AudioManager audio;

    TabletController(Context context, Consumer<String> say) {
        this.say = say;
        routines = new Routines(context);
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
    }

    /** Renvoie "" quand la phrase doit être traitée par la page NOVA. */
    String handle(String phrase) {
        Reply managed = routines.manage(phrase);
        if (managed != null) return remember(managed.text);
        String actions = routines.actions(phrase);
        List<CommandParser.Command> steps = CommandParser.parseAll(actions != null ? actions : phrase);
        if (steps.isEmpty()) return "";
        CommandParser.Kind first = steps.get(0).kind;
        if (first == CommandParser.Kind.REPEAT) return lastReply;
        // Une nouvelle commande remplace l'enchaînement en cours.
        STEPS.removeCallbacksAndMessages(null);
        if (first == CommandParser.Kind.STOP) return remember("C'est arrêté.");
        if (steps.size() == 1) return remember(run(steps.get(0)).text);
        STEPS.post(() -> runNext(steps, 0));
        return remember("C'est parti, " + steps.size() + " actions.");
    }

    Routines routines() { return routines; }

    private static String remember(String text) {
        if (!text.isEmpty()) lastReply = text;
        return text;
    }

    /** Un échec arrête la suite : les actions suivantes s'appliqueraient au mauvais écran. */
    private void runNext(List<CommandParser.Command> steps, int index) {
        CommandParser.Command c = steps.get(index);
        Reply reply = run(c);
        if (!reply.ok) {
            say.accept(remember("Je m'arrête à l'action " + (index + 1) + ". "
                    + (reply.text.isEmpty() ? "Je ne trouve pas l'application « " + c.text + " »." : reply.text)));
        } else if (c.kind == CommandParser.Kind.READ_SCREEN) {
            say.accept(reply.text);
        }
        if (reply.ok && index + 1 < steps.size()) STEPS.postDelayed(() -> runNext(steps, index + 1), pause(c));
    }

    /** Temps laissé à l'écran pour changer avant l'action suivante. */
    private static long pause(CommandParser.Command c) {
        switch (c.kind) {
            case WAIT: return c.value * 1000L;
            case OPEN_APP: case OPEN_URL: case SEARCH: case YOUTUBE: case MAPS: case DIRECTIONS: case PLAY_SEARCH:
            case OPEN_SETTINGS: case OPEN_WIFI: case OPEN_BLUETOOTH: case OPEN_CALENDAR: return 3000;
            case VOLUME_SET: case VOLUME_CHANGE: case BRIGHTNESS_SET: case BRIGHTNESS_CHANGE: case MUTE: case UNMUTE: return 200;
            default: return 1200;
        }
    }

    private Reply run(CommandParser.Command c) {
        try {
            return execute(c);
        } catch (RuntimeException e) {
            Log.w("NOVA", "Commande refusée : " + c.kind, e);
            return Reply.fail("La tablette a refusé cette commande.");
        }
    }

    private Reply execute(CommandParser.Command c) {
        switch (c.kind) {
            case HELP:
                return Reply.ok("Je pilote la tablette. Dites par exemple : ouvre YouTube, volume à cinquante, baisse la luminosité, "
                        + "alarme à sept heures, minuteur cinq minutes, ouvre l'agenda, accueil, retour, descends, "
                        + "appuie sur suivant, affiche les numéros, ou lis l'écran. Enchaînez avec « puis » : ouvre YouTube puis monte le son. "
                        + "Créez vos phrases : quand je dis cinéma, fais luminosité à 20 puis ouvre Netflix. Je connais aussi l'heure, la météo, les notes et les calculs.");
            case ASK: return Reply.fail(c.text);
            case OPEN_APP: return openApp(c.text);
            case OPEN_URL: return start(new Intent(Intent.ACTION_VIEW, Uri.parse(c.text)), "J'ouvre le site.", "Aucun navigateur n'est installé.");
            case SEARCH: return search(c.text);
            case OPEN_SETTINGS: return settings(Settings.ACTION_SETTINGS);
            case OPEN_WIFI: return settings(Settings.ACTION_WIFI_SETTINGS);
            case OPEN_BLUETOOTH: return settings(Settings.ACTION_BLUETOOTH_SETTINGS);

            case VOLUME_SET: return setVolume(c.value);
            case VOLUME_CHANGE: return setVolume(volume() + c.value);
            case MUTE:
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
                return Reply.ok("Son coupé.");
            case UNMUTE:
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                return Reply.ok("Son rétabli.");
            case BRIGHTNESS_SET: return setBrightness(c.value, false);
            case BRIGHTNESS_CHANGE: return setBrightness(c.value, true);
            case TORCH_ON: return torch(true);
            case TORCH_OFF: return torch(false);

            case PLAY: return media(KeyEvent.KEYCODE_MEDIA_PLAY, "Lecture.");
            case PAUSE: return media(KeyEvent.KEYCODE_MEDIA_PAUSE, "Pause.");
            case NEXT: return media(KeyEvent.KEYCODE_MEDIA_NEXT, "Suivant.");
            case PREVIOUS: return media(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Précédent.");

            case TIMER:
                return start(new Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, c.value)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, c.text.isEmpty() ? "NOVA" : c.text)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true), "Minuteur demandé pour " + spoken(c.value) + ".", NO_CLOCK);
            case SHOW_TIMERS: return start(new Intent(AlarmClock.ACTION_SHOW_TIMERS), "Voici vos minuteurs. Vous pouvez les arrêter ici.", NO_CLOCK);
            case ALARM: return alarm(c);
            case SHOW_ALARMS: return start(new Intent(AlarmClock.ACTION_SHOW_ALARMS), "Voici vos alarmes. Vous pouvez les désactiver ici.", NO_CLOCK);
            case OPEN_CALENDAR:
                return start(new Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon()
                        .appendPath("time").appendPath(String.valueOf(System.currentTimeMillis())).build()), "J'ouvre l'agenda.", NO_CALENDAR);
            case ADD_EVENT: return event(c, c.day == CommandParser.Day.OTHER
                    ? "Vérifiez la date dans l'agenda, puis enregistrez." : "L'événement est prêt, il reste à l'enregistrer.");
            case YOUTUBE: return web("https://www.youtube.com/results?search_query=", c.text, "Je cherche " + c.text + " sur YouTube.");
            case MAPS: return web("https://www.google.com/maps/search/?api=1&query=", c.text, "Je cherche " + c.text + " sur la carte.");
            case DIRECTIONS: return web("https://www.google.com/maps/dir/?api=1&destination=", c.text, "Itinéraire vers " + c.text + ".");
            case PLAY_SEARCH:
                return start(new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                        .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                        .putExtra(SearchManager.QUERY, c.text), "Je lance " + c.text + ".", "Aucune application de musique compatible n'est installée.");
            case WAIT: return Reply.ok("D'accord.");
            case STOP: case REPEAT: return Reply.ok("D'accord.");

            default:
                NovaAccessibilityService service = NovaAccessibilityService.instance;
                if (service == null) {
                    settings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    return Reply.fail("Pour cela, activez NOVA dans les réglages d'accessibilité.");
                }
                return service.perform(c);
        }
    }

    /** Android bloque les ouvertures demandées par une appli cachée, sauf depuis un service d'accessibilité actif. */
    private Context launcher() {
        NovaAccessibilityService service = NovaAccessibilityService.instance;
        return service != null ? service : context;
    }

    private Reply web(String url, String query, String ok) {
        return start(new Intent(Intent.ACTION_VIEW, Uri.parse(url + Uri.encode(query))), ok, "Aucun navigateur n'est installé.");
    }

    private Reply start(Intent intent, String ok, String missing) {
        try {
            launcher().startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return Reply.ok(ok);
        } catch (ActivityNotFoundException e) {
            return Reply.fail(missing);
        }
    }

    private Reply settings(String action) {
        return start(new Intent(action), "J'ouvre les paramètres.", "Cette page de paramètres n'existe pas sur cette tablette.");
    }

    private Reply openApp(String name) {
        PackageManager pm = context.getPackageManager();
        ResolveInfo best = null;
        int bestScore = 0;
        int bestLength = 0;
        for (ResolveInfo app : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String label = app.loadLabel(pm).toString();
            int score = CommandParser.match(name, label);
            if (score > bestScore || (score == bestScore && score > 0 && label.length() < bestLength)) {
                best = app;
                bestScore = score;
                bestLength = label.length();
            }
        }
        if (best == null) return Reply.NOT_HANDLED; // la page connaît quelques sites et propose sinon une recherche
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name);
        return start(launch, "J'ouvre " + best.loadLabel(pm) + ".", "Impossible d'ouvrir cette application.");
    }

    private Reply search(String query) {
        String ok = "Recherche en cours : " + query + ".";
        try {
            launcher().startActivity(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return Reply.ok(ok);
        } catch (ActivityNotFoundException e) {
            return start(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.fr/search?q=" + Uri.encode(query))), ok, "Aucun navigateur n'est installé.");
        }
    }

    private int volume() {
        return Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private Reply setVolume(int percent) {
        int p = Math.max(0, Math.min(100, percent));
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                Math.round(p / 100f * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), AudioManager.FLAG_SHOW_UI);
        return Reply.ok("Volume à " + volume() + " pour cent.");
    }

    private Reply setBrightness(int value, boolean relative) {
        if (!Settings.System.canWrite(context)) {
            start(writeSettingsIntent(context), "", "");
            return Reply.fail("Autorisez NOVA à modifier les paramètres, puis répétez la commande.");
        }
        ContentResolver resolver = context.getContentResolver();
        int current = Math.round(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 2.55f);
        int p = Math.max(1, Math.min(100, relative ? current + value : value));
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, Math.max(1, Math.round(p * 2.55f)));
        return Reply.ok("Luminosité à " + p + " pour cent.");
    }

    static Intent writeSettingsIntent(Context context) {
        return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.getPackageName()));
    }

    private Reply torch(boolean on) {
        CameraManager cameras = context.getSystemService(CameraManager.class);
        try {
            for (String id : cameras.getCameraIdList()) {
                if (Boolean.TRUE.equals(cameras.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    cameras.setTorchMode(id, on);
                    return Reply.ok(on ? "Lampe allumée." : "Lampe éteinte.");
                }
            }
        } catch (CameraAccessException e) {
            return Reply.fail("La lampe est utilisée par une autre application.");
        }
        return Reply.fail("Cette tablette n'a pas de lampe.");
    }

    private Reply media(int key, String reply) {
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
        return Reply.ok(reply);
    }

    /** Une alarme Android sonne à la prochaine occurrence de l'heure : tout autre jour passe par l'agenda. */
    private Reply alarm(CommandParser.Command c) {
        Calendar now = Calendar.getInstance();
        boolean laterToday = c.hour * 60 + c.minute > now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        String time = c.hour + " heures" + (c.minute == 0 ? "" : " " + c.minute);
        if (c.day == CommandParser.Day.TODAY && !laterToday) return Reply.fail(time + ", c'est déjà passé aujourd'hui.");
        if (c.day == CommandParser.Day.OTHER) {
            return event(c, "Une alarme ne peut viser que les prochaines vingt-quatre heures. J'ouvre l'agenda : choisissez la date.");
        }
        if (c.day == CommandParser.Day.TOMORROW && laterToday) {
            return event(c, "Cette alarme sonnerait aujourd'hui. J'ouvre donc l'agenda à la date de demain.");
        }
        return start(new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, c.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, c.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, c.text.isEmpty() ? "NOVA" : c.text)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
                (c.text.isEmpty() ? "Alarme demandée" : "Rappel demandé") + " pour " + (laterToday ? "" : "demain à ") + time + ".", NO_CLOCK);
    }

    private Reply event(CommandParser.Command c, String reply) {
        Intent intent = new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, c.text);
        if (c.day != CommandParser.Day.OTHER && (c.hour >= 0 || c.day == CommandParser.Day.TOMORROW)) {
            Calendar begin = Calendar.getInstance();
            if (c.day == CommandParser.Day.TOMORROW) begin.add(Calendar.DAY_OF_MONTH, 1);
            if (c.hour >= 0) {
                begin.set(Calendar.HOUR_OF_DAY, c.hour);
                begin.set(Calendar.MINUTE, c.minute);
                begin.set(Calendar.SECOND, 0);
            }
            intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin.getTimeInMillis())
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin.getTimeInMillis() + 3600000L);
        }
        return start(intent, reply, NO_CALENDAR);
    }

    private static String spoken(int seconds) {
        int h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
        String out = "";
        if (h > 0) out += h + (h > 1 ? " heures " : " heure ");
        if (m > 0) out += m + (m > 1 ? " minutes " : " minute ");
        if (s > 0) out += s + (s > 1 ? " secondes" : " seconde");
        return out.trim();
    }
}
