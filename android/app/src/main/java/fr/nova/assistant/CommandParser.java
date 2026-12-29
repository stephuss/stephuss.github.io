package fr.nova.assistant;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Transforme une phrase en commande tablette. Sans dépendance Android, donc testable sur PC. */
final class CommandParser {
    enum Kind {
        HELP, ASK, OPEN_APP, OPEN_URL, SEARCH, OPEN_SETTINGS, OPEN_WIFI, OPEN_BLUETOOTH,
        VOLUME_SET, VOLUME_CHANGE, MUTE, UNMUTE, BRIGHTNESS_SET, BRIGHTNESS_CHANGE, TORCH_ON, TORCH_OFF,
        PLAY, PAUSE, NEXT, PREVIOUS,
        TIMER, SHOW_TIMERS, ALARM, SHOW_ALARMS, OPEN_CALENDAR, ADD_EVENT,
        HOME, BACK, RECENTS, NOTIFICATIONS, CLOSE_NOTIFICATIONS, QUICK_SETTINGS, LOCK, SCREENSHOT,
        SCROLL_DOWN, SCROLL_UP, CLICK, WRITE,
        SWIPE_LEFT, SWIPE_RIGHT, LONG_CLICK, CLEAR_TEXT, ENTER, SPLIT_SCREEN, READ_SCREEN, SHOW_NUMBERS, HIDE_NUMBERS,
        YOUTUBE, MAPS, DIRECTIONS, PLAY_SEARCH, WAIT, STOP, REPEAT
    }

    /** Jour demandé pour une alarme ou un événement. */
    enum Day { UNSPECIFIED, TODAY, TOMORROW, OTHER }

    static final class Command {
        final Kind kind;
        String text = "";
        int value;          // pourcentage ou secondes
        int hour = -1;
        int minute;
        Day day = Day.UNSPECIFIED;

        Command(Kind kind) { this.kind = kind; }
        Command text(String s) { text = s; return this; }
        Command value(int v) { value = v; return this; }
    }

    private static final Map<String, Integer> NUMBERS = new HashMap<>();
    static {
        String[] units = {"zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix",
                "onze", "douze", "treize", "quatorze", "quinze", "seize"};
        for (int i = 0; i < units.length; i++) NUMBERS.put(units[i], i);
        NUMBERS.put("une", 1);
        String[] tens = {"vingt", "trente", "quarante", "cinquante", "soixante"};
        for (int i = 0; i < tens.length; i++) NUMBERS.put(tens[i], 20 + 10 * i);
        NUMBERS.put("cent", 100);
    }

    private static final String NUM = "(\\d+|" + String.join("|", NUMBERS.keySet()) + ")";
    private static final Pattern DURATION = Pattern.compile("\\b" + NUM + "\\s*(heures?|h|minutes?|min|secondes?|sec)\\b( et demie?)?");
    private static final Pattern CLOCK = Pattern.compile("\\b" + NUM
            + "\\s*(?:heures?|h|:)\\s*(?:" + NUM + "\\b|(et demie?)|(et quart)|(moins le quart))?");
    private static final Pattern DOMAIN = Pattern.compile("\\b((?:[a-z0-9-]+\\.)+[a-z]{2,})(/\\S*)?");
    private static final String OTHER_DAY = ".*\\b(apres demain|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche"
            + "|janvier|fevrier|mars|avril|mai|juin|juillet|aout|septembre|octobre|novembre|decembre|semaine|mois|tous les|chaque)\\b.*";

    private CommandParser() {}

    static String norm(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.FRENCH), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[’'\\-]", " ")
                .replaceAll("[?!,;\"«»]", " ")
                .replaceAll("\\.(?=\\s|$)", " ")
                .replaceAll("\\s+", " ").trim();
    }

    /** Retire « Nova », les formules de politesse et « peux-tu ». */
    static String strip(String input) {
        return input.trim().replaceFirst("(?i)^nova\\b[ ,]*", "")
                .replaceFirst("(?i)[ ,]*s['’ ]il (te|vous) pla[iî]t[ .!]*$", "")
                .replaceFirst("(?i)^(est-ce que )?(tu peux|peux-tu|peux tu|pouvez-vous) ", "").trim();
    }

    /**
     * Découpe « ouvre YouTube puis monte le son ». Une phrase n'est découpée que si chaque morceau est une commande ;
     * sinon elle est prise en entier. Liste vide si rien n'est reconnu.
     */
    static List<Command> parseAll(String input) {
        String raw = strip(input);
        List<Command> steps = parts(raw, "(?i)[ ,]+(?:et )?(?:puis|ensuite)[ ,]+(?:ensuite )?");
        if (steps != null) return steps;
        Command whole = parse(raw);
        // « et » fait souvent partie d'un texte dicté ou d'un rappel.
        boolean dictated = whole != null && (whole.kind == Kind.WRITE || whole.kind == Kind.ADD_EVENT
                || ((whole.kind == Kind.ALARM || whole.kind == Kind.TIMER) && !whole.text.isEmpty()));
        steps = dictated ? null : parts(raw, "(?i) et ");
        if (steps != null) return steps;
        steps = new ArrayList<>();
        if (whole != null) steps.add(whole);
        return steps;
    }

    private static List<Command> parts(String raw, String separator) {
        String[] parts = raw.split(separator);
        if (parts.length < 2) return null;
        List<Command> steps = new ArrayList<>();
        for (String part : parts) {
            List<Command> inner = separator.equals("(?i) et ") ? new ArrayList<>() : parseAll(part);
            if (inner.isEmpty()) {
                Command c = parse(part);
                if (c == null) return null;
                inner.add(c);
            }
            steps.addAll(inner);
        }
        return steps;
    }

    /** Renvoie null quand la phrase n'est pas une commande tablette (la page web la traite alors). */
    static Command parse(String input) {
        String raw = strip(input);
        String t = norm(raw);
        if (t.isEmpty()) return null;
        Matcher m;

        // Le contenu dicté passe avant tout : « écris monte le son » ne doit pas monter le son.
        m = Pattern.compile("(?i)^(?:[ÉéE]cri(?:s|re)|saisis|tape)\\s+(?!sur\\s)(.+)$").matcher(raw);
        if (m.matches()) return new Command(Kind.WRITE).text(m.group(1));
        m = Pattern.compile("^(?:appuie[sz]?|appuyer|clique[rz]?|touche|tape) (?:sur )?(?:(?:le )?bouton )?(.+)$").matcher(t);
        if (m.matches()) return new Command(Kind.CLICK).text(m.group(1));
        m = Pattern.compile("^(?:(?:fais un )?appui long|appuie longtemps|appuie longuement|reste appuye|maintiens) (?:sur )?(?:(?:le )?bouton )?(.+)$").matcher(t);
        if (m.matches()) return new Command(Kind.LONG_CLICK).text(m.group(1));
        m = Pattern.compile("(?i)^(?:cherche|recherche|trouve|mets|lance)\\s+(.+?)\\s+(?:sur|dans) (youtube|(?:google )?maps|la carte)$").matcher(raw);
        if (m.matches()) return new Command(m.group(2).equalsIgnoreCase("youtube") ? Kind.YOUTUBE : Kind.MAPS).text(m.group(1));
        m = Pattern.compile("(?i)^(?:(?:donne[- ]moi |calcule |lance )?(?:l['’])?itin[ée]raire (?:vers|pour|jusqu['’][àa])|emm[èe]ne[- ]moi [àa]|navigue (?:vers|jusqu['’][àa]))\\s+(.+)$").matcher(raw);
        if (m.matches()) return new Command(Kind.DIRECTIONS).text(m.group(1));
        if (t.matches("^(cherche|recherche|trouve) .+")) {
            return new Command(Kind.SEARCH).text(raw.replaceFirst("^\\S+\\s+", ""));
        }

        if (t.matches("^(ajoute|cree|mets|nouveau|planifie|prends)\\b.*\\b(agenda|calendrier|rendez vous|evenement)\\b.*")) return event(raw, t);
        if (t.matches("^(notes?|retiens|ajoute|combien|calcule)\\b.*")) return null;

        if (t.matches("^(aide|que sais tu faire|commandes)$")) return new Command(Kind.HELP);
        if (t.matches("^(stop|arrete|arrete tout|annule|tais toi)$")) return new Command(Kind.STOP);
        if (t.matches("^(repete|qu as tu dit)$")) return new Command(Kind.REPEAT);
        if (t.matches("^(attends|patiente)\\b.*")) {
            int s = duration(t);
            return s > 60 ? new Command(Kind.ASK).text("Une attente ne peut pas dépasser une minute.") : new Command(Kind.WAIT).value(s > 0 ? s : 2);
        }

        Command c = timeCommand(raw, t);
        if (c != null) return c;
        if (t.startsWith("rappelle moi")) return null;
        if (t.matches("^((ouvre|montre|affiche|lance) )?(l |le |mon )?(agenda|calendrier)$")) return new Command(Kind.OPEN_CALENDAR);

        c = soundAndScreen(t);
        if (c != null) return c;
        c = navigation(t);
        if (c != null) return c;

        m = Pattern.compile("(?i)^(?:joue|[ée]coute(?:r)?|mets la musique de|mets la chanson)\\s+(.+?)(?:\\s+sur (?:spotify|deezer|youtube music))?$").matcher(raw);
        if (m.matches()) return new Command(Kind.PLAY_SEARCH).text(m.group(1));

        m = Pattern.compile("^(?:ouvre|ouvrir|lance|demarre|va sur|affiche) (.+)$").matcher(t);
        if (!m.matches()) return null;
        String target = m.group(1).replace(" point ", ".");
        Matcher d = DOMAIN.matcher(norm(raw).contains(" point ") ? target : raw.toLowerCase(Locale.ROOT));
        if (d.find()) return new Command(Kind.OPEN_URL).text("https://" + d.group());
        if (target.matches("^(les |le |la )?(parametres?|reglages) (du |de |de la )?wi ?fi$")) return new Command(Kind.OPEN_WIFI);
        if (target.matches("^(les |le |la )?(parametres?|reglages) (du |de )?bluetooth$")) return new Command(Kind.OPEN_BLUETOOTH);
        if (target.matches("^(les )?(parametres|reglages)( de la tablette)?$")) return new Command(Kind.OPEN_SETTINGS);
        if (t.startsWith("affiche ")) return null;
        target = target.replaceFirst("^(l |le |la |les |mon |ma |mes )?(application |appli |site (de |du )?)?", "");
        return target.isEmpty() ? null : new Command(Kind.OPEN_APP).text(target);
    }

    private static Command timeCommand(String raw, String t) {
        boolean reminder = t.startsWith("rappelle moi");
        boolean alarm = t.matches(".*\\b(alarmes?|reveils?|reveille moi)\\b.*");
        boolean timer = t.matches(".*\\b(minuteurs?|timer|chrono|compte a rebours)\\b.*");
        if (!reminder && !alarm && !timer) return null;
        boolean cancel = t.matches("^(annule|stop|arrete|supprime|desactive)\\b.*");

        if (timer && !reminder) {
            if (cancel || t.matches("^(montre|affiche|ouvre)\\b.*")) return new Command(Kind.SHOW_TIMERS);
            int s = duration(t);
            if (s == 0) {
                Matcher bare = Pattern.compile("\\b" + NUM + "$").matcher(t);
                if (bare.find() && !bare.group(1).matches("une?")) s = number(bare.group(1)) * 60;
            }
            return checkedTimer(s, "");
        }
        if (alarm && !reminder && cancel) return new Command(Kind.SHOW_ALARMS);

        // « dans 2 heures » est un délai, pas 2 h du matin.
        if (t.matches(".*\\bdans\\b.*")) {
            int s = duration(t.substring(t.indexOf("dans")));
            if (s > 0) return checkedTimer(s, reminder ? label(raw) : "");
        }
        Command c = new Command(Kind.ALARM).text(reminder ? label(raw) : "");
        c.day = day(t);
        if (!clock(t, c)) {
            if (reminder) return null;
            if (t.matches("^(mes |les )?(alarmes?|reveils?)$|^(montre|affiche|ouvre|liste)\\b.*")) return new Command(Kind.SHOW_ALARMS);
            return new Command(Kind.ASK).text("À quelle heure ? Dites par exemple : alarme à sept heures trente.");
        }
        return c;
    }

    private static Command checkedTimer(int seconds, String label) {
        if (seconds <= 0) return new Command(Kind.ASK).text("Pour combien de temps ? Dites par exemple : minuteur cinq minutes.");
        if (seconds > 86400) return new Command(Kind.ASK).text("Un minuteur ne peut pas dépasser vingt-quatre heures.");
        return new Command(Kind.TIMER).value(seconds).text(label);
    }

    private static Command event(String raw, String t) {
        Command c = new Command(Kind.ADD_EVENT);
        c.day = day(t);
        clock(t, c);
        String title = raw.replaceFirst("(?i)^\\S+\\s+", "")
                .replaceFirst("(?i)\\s+(à|a|dans|sur)\\s+(l['’]|mon |le )(agenda|calendrier)", " ");
        title = clean(title).replaceFirst("(?i)^(un |une |le |l['’])", "");
        return c.text(title);
    }

    private static Day day(String t) {
        if (t.matches(OTHER_DAY) || t.matches(".*\\ble (\\d{1,2}|premier)\\b.*")) return Day.OTHER;
        if (t.matches(".*\\bdemain\\b.*")) return Day.TOMORROW;
        if (t.matches(".*\\b(aujourd hui|ce soir|ce matin|cet apres midi)\\b.*")) return Day.TODAY;
        return Day.UNSPECIFIED;
    }

    private static boolean clock(String t, Command c) {
        Matcher m = CLOCK.matcher(t);
        if (m.find()) {
            int h = number(m.group(1));
            int min = m.group(2) != null ? number(m.group(2)) : m.group(3) != null ? 30 : m.group(4) != null ? 15 : 0;
            // « vingt et une heures », « sept heures quarante cinq »
            if (t.substring(0, m.start()).endsWith("vingt et ") || t.substring(0, m.start()).endsWith("vingt ")) h += 20;
            if (m.group(2) != null && min >= 20 && min % 10 == 0) {
                Matcher u = Pattern.compile("^ (?:et )?" + NUM + "\\b").matcher(t.substring(m.end()));
                if (u.find() && number(u.group(1)) < 10) min += number(u.group(1));
            }
            if (h < 12 && t.matches(".*\\b(soir|apres midi)\\b.*")) h += 12;
            if (m.group(5) != null) { h = (h + 23) % 24; min = 45; }
            if (h == 24) h = 0;
            if (h > 23 || min > 59) return false;
            c.hour = h;
            c.minute = min;
            return true;
        }
        if (t.matches(".*\\b(a|pour) midi\\b.*")) c.hour = 12;
        else if (t.matches(".*\\bminuit\\b.*")) c.hour = 0;
        else return false;
        if (t.contains(" et demi")) c.minute = 30;
        return true;
    }

    private static int duration(String t) {
        if (t.matches(".*\\bdemi heure\\b.*")) return 1800;
        if (t.matches(".*\\btrois quarts? d heure\\b.*")) return 2700;
        if (t.matches(".*\\bquart d heure\\b.*")) return 900;
        Matcher m = DURATION.matcher(t);
        long total = 0;
        int end = 0;
        while (m.find()) {
            int n = number(m.group(1));
            // « vingt cinq minutes », « trente et une secondes »
            Matcher tens = Pattern.compile("\\b(vingt|trente|quarante|cinquante|soixante) (et )?$").matcher(t.substring(end, m.start()));
            if (n < 20 && tens.find()) n += NUMBERS.get(tens.group(1));
            int unit = m.group(2).startsWith("h") ? 3600 : m.group(2).startsWith("m") ? 60 : 1;
            total += (long) n * unit + (m.group(3) != null ? unit / 2 : 0);
            end = m.end();
        }
        Matcher tail = Pattern.compile("heures? (\\d{1,2})$").matcher(t);
        if (tail.find()) total += number(tail.group(1)) * 60L;
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    private static int number(String s) {
        Integer n = NUMBERS.get(s);
        if (n != null) return n;
        return s.length() > 6 ? 999999 : Integer.parseInt(s);
    }

    /** Numéro dicté (« 12 », « numéro cinq », « vingt trois »), ou -1. */
    static int spokenNumber(String text) {
        String t = norm(text).replaceFirst("^(le )?numero ", "");
        Matcher m = Pattern.compile("(?:(vingt|trente|quarante|cinquante|soixante) (?:et )?)?" + NUM).matcher(t);
        if (!m.matches()) return -1;
        return number(m.group(2)) + (m.group(1) == null ? 0 : NUMBERS.get(m.group(1)));
    }

    private static String label(String raw) {
        return clean(raw.replaceFirst("(?i)^rappelle[- ]moi\\s*", ""));
    }

    /** Retire l'heure, le délai et le jour pour ne garder que l'objet du rappel. */
    private static String clean(String s) {
        String n = "(\\d+|\\p{L}+)";
        return s.replaceAll("(?i)\\bdans (une demi-heure|un quart d['’]heure|" + n + " (heures?|minutes?|min|secondes?)( et demie?)?)", " ")
                .replaceAll("(?i)(?<!\\p{L})([Àà]|a|pour|vers) (midi|minuit|" + n + "\\s*(heures?|h|:)(\\s*\\d+| et demie?| et quart| moins le quart)?)(?!\\p{L})", " ")
                .replaceAll("(?i)(?<!\\p{L})((après-demain|demain|aujourd['’]hui)( matin| soir| après-midi)?|ce (matin|soir)|cet après-midi)(?!\\p{L})", " ")
                .replaceAll("(?i)\\b(du matin|du soir|de l['’]après-midi)", " ")
                .replaceAll("\\s+", " ").trim()
                .replaceFirst("(?i)^(de |d['’]|que |qu['’])", "").trim();
    }

    private static Command soundAndScreen(String t) {
        boolean off = t.matches("^(eteins|eteindre|arrete|coupe|desactive)\\b.*");
        if (t.matches(".*\\b(lampe|torche)\\b.*")) {
            if (off) return new Command(Kind.TORCH_OFF);
            if (t.matches("^(allume|allumer|active|mets)\\b.*|^(lampe )?torche$")) return new Command(Kind.TORCH_ON);
            return null;
        }
        boolean up = t.matches("^(monte|augmente|plus)\\b.*|.*\\bplus (fort|clair|lumineux)\\b.*");
        boolean down = t.matches("^(baisse|diminue|reduis|moins)\\b.*|.*\\b(moins (fort|clair|lumineux)|plus (sombre|bas))\\b.*");
        boolean max = t.matches(".*\\b(a fond|maximum|max|maximale?)\\b.*");
        boolean min = t.matches(".*\\b(minimum|min|minimale?)\\b.*");
        Matcher m = Pattern.compile("\\b" + NUM + "\\b(?: ?%| pour cent)?$").matcher(t);
        int n = m.find() ? number(m.group(1)) : -1;
        // « cinquante cinq » en toutes lettres
        if (n >= 0 && n < 10) {
            Matcher tens = Pattern.compile("\\b(vingt|trente|quarante|cinquante|soixante) (et )?$").matcher(t.substring(0, m.start()));
            if (tens.find()) n += NUMBERS.get(tens.group(1));
        }
        boolean relative = n >= 0 && t.substring(0, m.start()).endsWith("de ");

        boolean brightness = t.matches(".*\\b(luminosite|plus (clair|lumineux|sombre)|moins lumineux)\\b.*");
        boolean sound = t.matches(".*\\b(volume|son)\\b.*|^(plus|moins) fort$|^(monte|baisse) la musique$");
        if (!brightness && !sound) return null;
        if (!brightness) {
            if (t.matches("^(coupe|desactive|mute)\\b.*")) return new Command(Kind.MUTE);
            if (t.matches("^(remets|retablis|reactive|active)\\b.*") && n < 0) return new Command(Kind.UNMUTE);
        }
        Kind set = brightness ? Kind.BRIGHTNESS_SET : Kind.VOLUME_SET;
        Kind change = brightness ? Kind.BRIGHTNESS_CHANGE : Kind.VOLUME_CHANGE;
        if (max) return new Command(set).value(100);
        if (min) return new Command(set).value(0);
        if (n >= 0 && !relative) return n > 100 ? new Command(Kind.ASK).text("Donnez une valeur entre zéro et cent.") : new Command(set).value(n);
        int step = relative ? Math.min(n, 100) : 15;
        if (up) return new Command(change).value(step);
        if (down) return new Command(change).value(-step);
        return null;
    }

    private static Command navigation(String t) {
        Matcher m;
        String track = "(musique|piste|chanson|morceau|titre|video)";
        if (t.matches("^((mets|passe) )?(la |le |a la |au )?" + track + " suivante?$|^suivante?$")) return new Command(Kind.NEXT);
        if (t.matches("^((mets|passe|remets) )?(la |le |a la |au )?" + track + " precedente?$|^precedente?$")) return new Command(Kind.PREVIOUS);
        if (t.matches("^(mets )?(en )?pause$|^(mets )?(la |en )?(musique |video )?en pause$|^mets (la )?(musique|video) en pause$|^(arrete|stoppe?|coupe) (la )?(musique|lecture|video)$")) return new Command(Kind.PAUSE);
        if (t.matches("^(lecture|play)$|^(mets|joue|lance|reprends|relance|remets) (de )?(la )?(musique|lecture|video)$")) return new Command(Kind.PLAY);

        if (t.matches("^((retourne|retour|va|reviens|aller) )?((a|sur|vers) )?(l )?(ecran d )?accueil$")) return new Command(Kind.HOME);
        if (t.matches("^(retour|retour (en )?arriere|reviens( en arriere)?|en arriere|page precedente)$")) return new Command(Kind.BACK);
        if (t.matches("^(\\w+ )?(les )?(applications|applis) (recentes|ouvertes)$|^multitache$")) return new Command(Kind.RECENTS);
        if (t.matches("^(ferme|masque) (les |le volet des )?notifications$")) return new Command(Kind.CLOSE_NOTIFICATIONS);
        if (t.matches("^((ouvre|affiche|montre) )?(les |mes )?notifications$")) return new Command(Kind.NOTIFICATIONS);
        if (t.matches("^((ouvre|affiche|montre) )?(les )?(reglages|parametres) rapides$")) return new Command(Kind.QUICK_SETTINGS);
        if (t.matches("^verrouille( (la tablette|l ecran))?$|^eteins (l ecran|la tablette)$")) return new Command(Kind.LOCK);
        if (t.matches("^((fais|prends) )?(une )?capture( d ecran)?$")) return new Command(Kind.SCREENSHOT);
        if (t.matches("^(descends|plus bas|page suivante|(defile|fais defiler)( vers le bas| en bas)?)$")) return new Command(Kind.SCROLL_DOWN);
        if (t.matches("^(balaie|balaye|glisse|defile|fais defiler) (vers |a )?(la )?gauche$")) return new Command(Kind.SWIPE_LEFT);
        if (t.matches("^(balaie|balaye|glisse|defile|fais defiler) (vers |a )?(la )?droite$")) return new Command(Kind.SWIPE_RIGHT);
        if (t.matches("^(efface|supprime|vide) (le |tout le )?texte$|^efface tout$")) return new Command(Kind.CLEAR_TEXT);
        if (t.matches("^(valide|entree|appuie sur entree)$")) return new Command(Kind.ENTER);
        if (t.matches("^((mets|active|quitte|ferme) )?(l |en )?(ecran (partage|divise))$|^partage l ecran$")) return new Command(Kind.SPLIT_SCREEN);
        if (t.matches("^(lis|lire|lis moi) (l ecran|la page|ce qui est (a l ecran|affiche))$|^(que vois tu|qu est ce qui est affiche)$")) return new Command(Kind.READ_SCREEN);
        if (t.matches("^((affiche|montre|mets) )?(les )?numeros$")) return new Command(Kind.SHOW_NUMBERS);
        if (t.matches("^(cache|masque|enleve|retire|ferme) (les )?numeros$")) return new Command(Kind.HIDE_NUMBERS);
        m = Pattern.compile("^(?:le )?numero " + NUM + "$").matcher(t);
        if (m.matches()) return new Command(Kind.CLICK).text(m.group(1));
        if (t.matches("^(remonte|monte|plus haut|(defile|fais defiler) (vers le|en) haut)$")) return new Command(Kind.SCROLL_UP);
        return null;
    }

    /** Qualité de correspondance entre un nom demandé et un libellé : 0 = aucune, 3 = exacte. */
    static int match(String wanted, String label) {
        String w = norm(wanted), l = norm(label);
        if (w.isEmpty() || l.isEmpty()) return 0;
        if (l.equals(w) || l.replace(" ", "").equals(w.replace(" ", ""))) return 3;
        if (w.length() < 3) return 0;
        if (l.startsWith(w + " ")) return 2;
        return (" " + l + " ").contains(" " + w + " ") ? 1 : 0;
    }
}
