package fr.nova.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Phrases personnelles qui déclenchent une suite de commandes. */
final class Routines {
    private static final Pattern DEFINE = Pattern.compile("(?i)^quand je dis\\s+[«\"]?\\s*(.+?)\\s*[»\"]?[ ,:]+(?:(?:tu )?fai[st]|alors|ex[ée]cute)\\s+(.+)$");
    private static final Pattern DEFINE_SHORT = Pattern.compile("(?i)^quand je dis\\s+[«\"]?\\s*(.+?)\\s*[»\"]?[ ,:]+((?:ouvre|lance|mets|coupe|baisse|monte|allume|[ée]teins)\\s.+)$");
    private static final Pattern DELETE = Pattern.compile("^(?:supprime|efface|oublie) (?:la |ma )?routine (.+)$");
    private static final Pattern RUN = Pattern.compile("^(?:(?:lance|demarre|execute) )?(?:la |ma )?routine (.+)$");

    private final SharedPreferences store;

    Routines(Context context) { store = context.getSharedPreferences("routines", Context.MODE_PRIVATE); }

    /** Commandes de gestion (créer, lister, supprimer) ; null si la phrase n'en est pas une. */
    Reply manage(String phrase) {
        String raw = CommandParser.strip(phrase), t = CommandParser.norm(raw);
        if (t.startsWith("quand je dis ")) {
            Matcher m = DEFINE.matcher(raw);
            if (!m.matches()) m = DEFINE_SHORT.matcher(raw);
            return m.matches() ? save(m.group(1), m.group(2))
                    : Reply.fail("Dites par exemple : quand je dis cinéma, fais luminosité à 20 puis ouvre Netflix.");
        }
        if (t.matches("^((liste|affiche|montre|lis|quelles sont) )?(mes|les) routines$")) {
            Map<String, String> all = all();
            return Reply.ok(all.isEmpty() ? "Vous n'avez aucune routine. Dites : quand je dis cinéma, fais luminosité à 20 puis ouvre Netflix."
                    : "Vos routines : " + String.join(", ", all.keySet()) + ".");
        }
        Matcher m = DELETE.matcher(t);
        return m.matches() ? delete(m.group(1)) : null;
    }

    /** Suite de commandes associée à la phrase, ou null. */
    String actions(String phrase) {
        String t = CommandParser.norm(CommandParser.strip(phrase));
        String found = store.getString(t, null);
        if (found != null) return found;
        Matcher m = RUN.matcher(t);
        return m.matches() ? store.getString(m.group(1), null) : null;
    }

    Map<String, String> all() {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, ?> e : store.getAll().entrySet()) out.put(e.getKey(), String.valueOf(e.getValue()));
        return out;
    }

    Reply save(String name, String actions) {
        String key = CommandParser.norm(name);
        if (key.isEmpty()) return Reply.fail("Donnez un nom à la routine.");
        if (CommandParser.parse(key) != null) return Reply.fail("« " + key + " » est déjà une commande. Choisissez une autre phrase.");
        List<CommandParser.Command> steps = CommandParser.parseAll(actions);
        if (steps.isEmpty()) return Reply.fail("Je n'ai pas compris toutes les actions. Séparez-les par « puis ».");
        for (CommandParser.Command c : steps) if (c.kind == CommandParser.Kind.ASK) return Reply.fail(c.text);
        store.edit().putString(key, actions.trim()).apply();
        return Reply.ok("Routine « " + key + " » enregistrée, " + steps.size() + (steps.size() > 1 ? " actions." : " action."));
    }

    Reply delete(String name) {
        String key = CommandParser.norm(name);
        if (!store.contains(key)) return Reply.fail("Je ne connais pas la routine « " + key + " ».");
        store.edit().remove(key).apply();
        return Reply.ok("Routine « " + key + " » supprimée.");
    }
}
