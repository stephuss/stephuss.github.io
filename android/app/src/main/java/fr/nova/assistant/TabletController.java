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
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Calendar;

/** Exécute les commandes tablette et renvoie la phrase à dire. */
final class TabletController {
    private static final String NO_CLOCK = "Aucune application d'horloge compatible n'est installée.";
    private static final String NO_CALENDAR = "Aucune application d'agenda n'est installée.";

    private final Context context;
    private final AudioManager audio;

    TabletController(Context context) {
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
    }

    /** Renvoie "" quand la phrase doit être traitée par la page NOVA. */
    String handle(String phrase) {
        CommandParser.Command c = CommandParser.parse(phrase);
        if (c == null) return "";
        try {
            return execute(c);
        } catch (RuntimeException e) {
            Log.w("NOVA", "Commande refusée : " + c.kind, e);
            return "La tablette a refusé cette commande.";
        }
    }

    private String execute(CommandParser.Command c) {
        switch (c.kind) {
            case HELP:
                return "Je pilote la tablette. Dites par exemple : ouvre YouTube, volume à cinquante, baisse la luminosité, "
                        + "alarme à sept heures, minuteur cinq minutes, ouvre l'agenda, accueil, retour, descends, "
                        + "ou appuie sur suivant. Je connais aussi l'heure, la météo, les notes et les calculs.";
            case ASK: return c.text;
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
                return "Son coupé.";
            case UNMUTE:
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                return "Son rétabli.";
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
            default:
                NovaAccessibilityService service = NovaAccessibilityService.instance;
                if (service == null) {
                    settings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    return "Pour cela, activez NOVA dans les réglages d'accessibilité.";
                }
                return service.perform(c);
        }
    }

    private String start(Intent intent, String ok, String missing) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return ok;
        } catch (ActivityNotFoundException e) {
            return missing;
        }
    }

    private String settings(String action) {
        return start(new Intent(action), "J'ouvre les paramètres.", "Cette page de paramètres n'existe pas sur cette tablette.");
    }

    private String openApp(String name) {
        PackageManager pm = context.getPackageManager();
        ResolveInfo best = null;
        int bestScore = 0;
        int bestLength = 0;
        for (ResolveInfo app : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PackageManager.ResolveInfoFlags.of(0))) {
            String label = app.loadLabel(pm).toString();
            int score = CommandParser.match(name, label);
            if (score > bestScore || (score == bestScore && score > 0 && label.length() < bestLength)) {
                best = app;
                bestScore = score;
                bestLength = label.length();
            }
        }
        if (best == null) return ""; // la page connaît quelques sites et propose sinon une recherche
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name);
        return start(launch, "J'ouvre " + best.loadLabel(pm) + ".", "Impossible d'ouvrir cette application.");
    }

    private String search(String query) {
        String ok = "Recherche en cours : " + query + ".";
        try {
            context.startActivity(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return ok;
        } catch (ActivityNotFoundException e) {
            return start(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.fr/search?q=" + Uri.encode(query))), ok, "Aucun navigateur n'est installé.");
        }
    }

    private int volume() {
        return Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private String setVolume(int percent) {
        int p = Math.max(0, Math.min(100, percent));
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                Math.round(p / 100f * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), AudioManager.FLAG_SHOW_UI);
        return "Volume à " + volume() + " pour cent.";
    }

    private String setBrightness(int value, boolean relative) {
        if (!Settings.System.canWrite(context)) {
            start(writeSettingsIntent(context), "", "");
            return "Autorisez NOVA à modifier les paramètres, puis répétez la commande.";
        }
        ContentResolver resolver = context.getContentResolver();
        int current = Math.round(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 2.55f);
        int p = Math.max(1, Math.min(100, relative ? current + value : value));
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, Math.max(1, Math.round(p * 2.55f)));
        return "Luminosité à " + p + " pour cent.";
    }

    static Intent writeSettingsIntent(Context context) {
        return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.getPackageName()));
    }

    private String torch(boolean on) {
        CameraManager cameras = context.getSystemService(CameraManager.class);
        try {
            for (String id : cameras.getCameraIdList()) {
                if (Boolean.TRUE.equals(cameras.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    cameras.setTorchMode(id, on);
                    return on ? "Lampe allumée." : "Lampe éteinte.";
                }
            }
        } catch (CameraAccessException e) {
            return "La lampe est utilisée par une autre application.";
        }
        return "Cette tablette n'a pas de lampe.";
    }

    private String media(int key, String reply) {
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
        return reply;
    }

    /** Une alarme Android sonne à la prochaine occurrence de l'heure : tout autre jour passe par l'agenda. */
    private String alarm(CommandParser.Command c) {
        Calendar now = Calendar.getInstance();
        boolean laterToday = c.hour * 60 + c.minute > now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        String time = c.hour + " heures" + (c.minute == 0 ? "" : " " + c.minute);
        if (c.day == CommandParser.Day.TODAY && !laterToday) return time + ", c'est déjà passé aujourd'hui.";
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

    private String event(CommandParser.Command c, String reply) {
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
