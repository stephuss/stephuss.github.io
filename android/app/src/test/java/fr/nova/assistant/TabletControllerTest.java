package fr.nova.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.accessibilityservice.AccessibilityService;
import android.app.AppOpsManager;
import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Process;
import android.provider.AlarmClock;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {31, 34})
public class TabletControllerTest {
    private Application app;
    private TabletController controller;
    private final List<String> said = new ArrayList<>();

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        controller = new TabletController(app, said::add);
    }

    private Intent started() { return shadowOf(app).getNextStartedActivity(); }

    @Test public void timer() {
        assertEquals("Minuteur demandé pour 1 heure 30 minutes.", controller.handle("minuteur 1 heure 30"));
        Intent i = started();
        assertEquals(AlarmClock.ACTION_SET_TIMER, i.getAction());
        assertEquals(5400, i.getIntExtra(AlarmClock.EXTRA_LENGTH, 0));
    }

    @Test public void alarm() {
        controller.handle("alarme à 7h30");
        Intent i = started();
        assertEquals(AlarmClock.ACTION_SET_ALARM, i.getAction());
        assertEquals(7, i.getIntExtra(AlarmClock.EXTRA_HOUR, -1));
        assertEquals(30, i.getIntExtra(AlarmClock.EXTRA_MINUTES, -1));
    }

    @Test public void alarmForAnotherDayOpensCalendar() {
        controller.handle("réveille-moi lundi à 8h");
        assertEquals(Intent.ACTION_INSERT, started().getAction());
    }

    @Test public void volume() {
        AudioManager audio = app.getSystemService(AudioManager.class);
        controller.handle("volume à fond");
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        controller.handle("volume à 0");
        assertEquals(0, audio.getStreamVolume(AudioManager.STREAM_MUSIC));
    }

    private void allowWriteSettings(int mode) {
        shadowOf(app.getSystemService(AppOpsManager.class))
                .setMode(AppOpsManager.OPSTR_WRITE_SETTINGS, Process.myUid(), app.getPackageName(), mode);
    }

    @Test public void brightnessNeedsPermission() {
        allowWriteSettings(AppOpsManager.MODE_ERRORED);
        assertTrue(controller.handle("luminosité à 50").startsWith("Autorisez NOVA"));
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, started().getAction());

        allowWriteSettings(AppOpsManager.MODE_ALLOWED);
        assertEquals("Luminosité à 50 pour cent.", controller.handle("luminosité à 50"));
        assertEquals(128, Settings.System.getInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 0));
        assertEquals("Luminosité à 35 pour cent.", controller.handle("baisse la luminosité"));
    }

    @Test public void opensInstalledAppOnly() throws Exception {
        ComponentName photos = new ComponentName("com.example.photos", "com.example.photos.Main");
        shadowOf(app.getPackageManager()).addActivityIfNotPresent(photos).nonLocalizedLabel = "Photos";
        IntentFilter launcher = new IntentFilter(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        shadowOf(app.getPackageManager()).addIntentFilterForActivity(photos, launcher);
        assertEquals("J'ouvre Photos.", controller.handle("ouvre photos"));
        assertEquals(photos, started().getComponent());
        assertEquals("", controller.handle("ouvre une appli inconnue"));
        assertNull(started());
    }

    @Test public void navigationAsksForAccessibilityThenWorks() {
        NovaAccessibilityService.instance = null;
        assertTrue(controller.handle("retour").contains("accessibilité"));
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, started().getAction());

        NovaAccessibilityService service = Robolectric.setupService(NovaAccessibilityService.class);
        service.onServiceConnected();
        assertNotNull(NovaAccessibilityService.instance);
        controller.handle("retour");
        assertEquals(1, shadowOf((AccessibilityService) service).getGlobalActionsPerformed().size());
        controller.handle("descends");
        assertFalse(shadowOf((AccessibilityService) service).getGesturesDispatched().isEmpty());
        service.onDestroy();
        assertNull(NovaAccessibilityService.instance);
    }

    @Test public void routineRunsItsSteps() {
        AudioManager audio = app.getSystemService(AudioManager.class);
        assertEquals("Routine « cinema » enregistrée, 2 actions.", controller.handle("Quand je dis cinéma, fais volume à fond puis minuteur 5 minutes"));
        assertEquals("C'est parti, 2 actions.", controller.handle("cinéma"));
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS);
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        assertEquals(AlarmClock.ACTION_SET_TIMER, started().getAction());
        assertTrue(said.isEmpty());
        assertEquals("Vos routines : cinema.", controller.handle("mes routines"));
        assertEquals("Routine « cinema » supprimée.", controller.handle("supprime la routine cinéma"));
        assertEquals("", controller.handle("cinéma"));
    }

    @Test public void routineRefusesWhatItCannotRun() {
        assertTrue(controller.handle("quand je dis retour, fais volume à 0").contains("déjà une commande"));
        assertTrue(controller.handle("quand je dis magie, fais disparaître le lapin").contains("pas compris"));
        assertTrue(controller.routines().all().isEmpty());
    }

    @Test public void chainStopsAtFirstFailure() {
        controller.handle("ouvre inconnue puis minuteur 5 minutes");
        ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS);
        assertNull(started());
        assertTrue(said.get(0).startsWith("Je m'arrête à l'action 1"));
    }

    @Test public void stopCancelsTheRest() {
        controller.handle("volume à 0 puis attends 10 secondes puis minuteur 5 minutes");
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS);
        controller.handle("stop");
        ShadowLooper.idleMainLooper(30, TimeUnit.SECONDS);
        assertNull(started());
    }

    @Test public void screenOpensAndCloses() {
        Robolectric.buildActivity(MainActivity.class).setup().pause().stop().destroy();
    }
}
