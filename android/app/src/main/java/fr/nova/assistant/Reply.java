package fr.nova.assistant;

/** Phrase à dire, et réussite ou non de la commande : un échec arrête un enchaînement. */
final class Reply {
    /** La phrase n'est pas une commande tablette : la page NOVA la traite. */
    static final Reply NOT_HANDLED = new Reply("", false);

    final String text;
    final boolean ok;

    private Reply(String text, boolean ok) {
        this.text = text;
        this.ok = ok;
    }

    static Reply ok(String text) { return new Reply(text, true); }
    static Reply fail(String text) { return new Reply(text, false); }
}
