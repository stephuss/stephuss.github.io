package fr.nova.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CommandParserTest {
    private static String p(String s) {
        CommandParser.Command c = CommandParser.parse(s);
        if (c == null) return null;
        String r = c.kind.name();
        if (c.value != 0) r += " " + c.value;
        if (c.hour >= 0) r += String.format(" %02d:%02d", c.hour, c.minute);
        if (c.day != CommandParser.Day.UNSPECIFIED) r += " " + c.day;
        if (!c.text.isEmpty() && c.kind != CommandParser.Kind.ASK) r += " [" + c.text + "]";
        return r;
    }

    @Test public void appsAndSites() {
        assertEquals("OPEN_APP [youtube]", p("Ouvre YouTube"));
        assertEquals("OPEN_APP [photos]", p("Nova, lance l'application Photos s'il te plaît"));
        assertEquals("OPEN_URL [https://lemonde.fr]", p("Va sur lemonde.fr"));
        assertEquals("OPEN_URL [https://lemonde.fr]", p("ouvre lemonde point fr"));
        assertEquals("OPEN_URL [https://mon-site.fr/page]", p("ouvre le site mon-site.fr/page"));
        assertEquals("SEARCH [recette de crêpes]", p("Cherche recette de crêpes"));
        assertEquals("SEARCH [volume du cylindre]", p("cherche volume du cylindre"));
        assertEquals("OPEN_SETTINGS", p("Ouvre les paramètres"));
        assertEquals("OPEN_WIFI", p("ouvre les paramètres wi-fi"));
    }

    @Test public void soundAndScreen() {
        assertEquals("VOLUME_CHANGE 15", p("Monte le son"));
        assertEquals("VOLUME_CHANGE -20", p("baisse le volume de 20 %"));
        assertEquals("VOLUME_SET 50", p("Volume à 50 %"));
        assertEquals("VOLUME_SET 55", p("mets le volume à cinquante-cinq pour cent"));
        assertEquals("VOLUME_SET 100", p("volume à fond"));
        assertEquals("ASK", p("volume à 300"));
        assertEquals("MUTE", p("coupe le son"));
        assertEquals("UNMUTE", p("remets le son"));
        assertEquals("BRIGHTNESS_SET 30", p("luminosité à 30"));
        assertEquals("BRIGHTNESS_CHANGE -15", p("Baisse la luminosité"));
        assertEquals("BRIGHTNESS_CHANGE -15", p("écran plus sombre"));
        assertEquals("TORCH_ON", p("allume la lampe torche"));
        assertEquals("TORCH_OFF", p("éteins la lampe"));
        assertEquals("PAUSE", p("mets la musique en pause"));
        assertEquals("PAUSE", p("pause"));
        assertEquals("PLAY", p("reprends la lecture"));
        assertEquals("NEXT", p("chanson suivante"));
    }

    @Test public void timers() {
        assertEquals("TIMER 300", p("Minuteur 5 minutes"));
        assertEquals("TIMER 300", p("lance un minuteur de cinq minutes"));
        assertEquals("TIMER 1500", p("minuteur vingt-cinq minutes"));
        assertEquals("TIMER 5400", p("minuteur 1 heure 30"));
        assertEquals("TIMER 5400", p("minuteur une heure et demie"));
        assertEquals("TIMER 90", p("minuteur 1 minute 30 secondes"));
        assertEquals("TIMER 900", p("minuteur d'un quart d'heure"));
        assertEquals("ASK", p("lance un minuteur"));
        assertEquals("ASK", p("minuteur 99999999999 heures"));
        assertEquals("SHOW_TIMERS", p("annule le minuteur"));
        assertEquals("TIMER 600 [sortir le pain]", p("Rappelle-moi dans 10 minutes de sortir le pain"));
        assertEquals("TIMER 1200", p("réveille-moi dans 20 minutes"));
    }

    @Test public void alarms() {
        assertEquals("ALARM 07:30", p("Alarme à 7h30"));
        assertEquals("ALARM 07:30", p("mets une alarme à sept heures trente"));
        assertEquals("ALARM 07:45", p("alarme à sept heures quarante-cinq"));
        assertEquals("ALARM 07:30", p("mets le réveil à 7 heures et demie"));
        assertEquals("ALARM 06:45", p("alarme à 7 heures moins le quart"));
        assertEquals("ALARM 19:45", p("alarme à 8 heures moins le quart du soir"));
        assertEquals("ALARM 21:00", p("alarme à vingt et une heures"));
        assertEquals("ALARM 08:00 TOMORROW", p("Réveille-moi demain à 8 heures"));
        assertEquals("ALARM 08:00 OTHER", p("Réveille-moi lundi à 8h"));
        assertEquals("ALARM 12:00", p("alarme à midi"));
        assertEquals("ALARM 15:30 [sortir les poubelles]", p("Rappelle-moi à 15h30 de sortir les poubelles"));
        assertEquals("ALARM 20:00 TODAY [appeler Paul]", p("rappelle-moi ce soir à 8 heures d'appeler Paul"));
        assertEquals("ALARM 15:00 TOMORROW [sortir les poubelles]", p("Rappelle-moi de sortir les poubelles demain à 15 heures"));
        assertEquals("ALARM 15:00 [finir ce rapport]", p("Rappelle-moi à 15h de finir ce rapport"));
        assertEquals("ASK", p("mets une alarme"));
        assertEquals("ASK", p("alarme à 27h"));
        assertEquals("SHOW_ALARMS", p("affiche mes alarmes"));
    }

    @Test public void calendar() {
        assertEquals("OPEN_CALENDAR", p("ouvre mon agenda"));
        assertEquals("ADD_EVENT 14:00 TOMORROW [rendez-vous dentiste]", p("Ajoute un rendez-vous dentiste demain à 14 heures"));
        assertEquals("ADD_EVENT [réunion de section]", p("ajoute réunion de section à mon agenda"));
    }

    @Test public void navigation() {
        assertEquals("HOME", p("Retour à l'accueil"));
        assertEquals("HOME", p("écran d'accueil"));
        assertEquals("BACK", p("retour"));
        assertEquals("RECENTS", p("affiche les applications récentes"));
        assertEquals("NOTIFICATIONS", p("ouvre les notifications"));
        assertEquals("CLOSE_NOTIFICATIONS", p("ferme les notifications"));
        assertEquals("SCROLL_DOWN", p("descends"));
        assertEquals("SCROLL_UP", p("fais défiler vers le haut"));
        assertEquals("SCREENSHOT", p("fais une capture d'écran"));
        assertEquals("CLICK [envoyer]", p("Appuie sur Envoyer"));
        assertEquals("CLICK [suivant]", p("clique sur le bouton suivant"));
        assertEquals("CLICK [ok]", p("tape sur OK"));
        assertEquals("WRITE [Bonjour à tous, monte le son !]", p("Écris Bonjour à tous, monte le son !"));
    }

    private static String all(String s) {
        StringBuilder out = new StringBuilder();
        for (CommandParser.Command c : CommandParser.parseAll(s)) out.append(c.kind).append(c.text.isEmpty() ? "" : "[" + c.text + "]").append(' ');
        return out.toString().trim();
    }

    @Test public void chains() {
        assertEquals("OPEN_APP[youtube] VOLUME_CHANGE", all("Ouvre YouTube puis monte le son"));
        assertEquals("OPEN_APP[youtube] VOLUME_CHANGE", all("ouvre YouTube et monte le son"));
        assertEquals("VOLUME_SET BRIGHTNESS_SET LOCK", all("volume à 0 et luminosité à 5, puis verrouille"));
        assertEquals("WRITE[bonjour et merci] CLICK[envoyer]", all("écris bonjour et merci puis appuie sur envoyer"));
        assertEquals("WRITE[pause et monte le son]", all("écris pause et monte le son"));
        assertEquals("WRITE[du pain puis du lait]", all("écris du pain puis du lait"));
        assertEquals("SEARCH[Tom et Jerry]", all("cherche Tom et Jerry"));
        assertEquals("ALARM[sortir et pause]", all("rappelle-moi à 15h de sortir et pause"));
        assertEquals("ALARM", all("alarme à sept heures et demie"));
        assertEquals("OPEN_APP[youtube] WAIT CLICK[rechercher]", all("ouvre youtube puis attends 5 secondes puis appuie sur rechercher"));
        assertEquals("", all("note ouvre la porte puis monte le son"));
    }

    @Test public void newCommands() {
        assertEquals("YOUTUBE [recette de crêpes]", p("cherche recette de crêpes sur YouTube"));
        assertEquals("MAPS [boulangerie]", p("trouve boulangerie sur la carte"));
        assertEquals("DIRECTIONS [Lyon Part-Dieu]", p("itinéraire vers Lyon Part-Dieu"));
        assertEquals("DIRECTIONS [la gare]", p("emmène-moi à la gare"));
        assertEquals("PLAY_SEARCH [Édith Piaf]", p("joue Édith Piaf sur Spotify"));
        assertEquals("PLAY", p("joue la musique"));
        assertEquals("LONG_CLICK [photo]", p("appui long sur photo"));
        assertEquals("SWIPE_LEFT", p("balaie vers la gauche"));
        assertEquals("SCROLL_DOWN", p("défile vers le bas"));
        assertEquals("READ_SCREEN", p("lis l'écran"));
        assertEquals("SHOW_NUMBERS", p("affiche les numéros"));
        assertEquals("CLICK [12]", p("numéro 12"));
        assertEquals("CLEAR_TEXT", p("efface le texte"));
        assertEquals("ENTER", p("valide"));
        assertEquals("SPLIT_SCREEN", p("écran partagé"));
        assertEquals("STOP", p("stop"));
        assertEquals("WAIT 3", p("attends 3 secondes"));
        assertEquals(23, CommandParser.spokenNumber("vingt-trois"));
        assertEquals(5, CommandParser.spokenNumber("numéro 5"));
        assertEquals(-1, CommandParser.spokenNumber("envoyer"));
    }

    @Test public void leftToTheWebPage() {
        for (String s : new String[]{"bonjour", "météo", "quelle heure est-il", "note acheter du pain", "note ouvre la porte",
                "rappelle-moi d'acheter du pain", "lis mes notes", "efface mes notes", "combien font 12 fois 8", "batterie",
                "diagnostic", "merci", "plein écran", "au revoir", ""}) {
            assertNull(s, p(s));
        }
    }

    @Test public void matching() {
        assertEquals(3, CommandParser.match("youtube", "YouTube"));
        assertEquals(3, CommandParser.match("you tube", "YouTube"));
        assertEquals(2, CommandParser.match("youtube", "YouTube Music"));
        assertEquals(1, CommandParser.match("maps", "Google Maps"));
        assertEquals(0, CommandParser.match("ok", "Look ok"));
        assertEquals(0, CommandParser.match("son", "Personnes"));
    }
}
