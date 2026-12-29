package fr.nova.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.List;

/** Une écoute vocale en français. À utiliser depuis le thread principal. */
final class Speech implements RecognitionListener {
    interface Listener {
        void onListening();
        void onText(String text, boolean isFinal);
        /** Appelé une seule fois par écoute ; error est null si tout s'est bien passé. */
        void onEnd(String error);
    }

    private final Context context;
    private final Listener listener;
    private SpeechRecognizer recognizer;
    private boolean active;

    Speech(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    boolean isActive() { return active; }

    void start() {
        if (active) return;
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.onEnd("service-not-allowed");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(this);
        }
        active = true;
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true));
    }

    /** Termine l'écoute et laisse arriver le résultat de ce qui a été dit. */
    void stop() { if (active) recognizer.stopListening(); }

    void cancel() {
        if (!active) return;
        recognizer.cancel();
        end(null);
    }

    void destroy() {
        active = false;
        if (recognizer != null) recognizer.destroy();
        recognizer = null;
    }

    private void end(String error) {
        if (!active) return;
        active = false;
        listener.onEnd(error);
    }

    private static String best(Bundle results) {
        List<String> all = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return all == null || all.isEmpty() ? "" : all.get(0);
    }

    @Override public void onReadyForSpeech(Bundle params) { if (active) listener.onListening(); }

    @Override public void onPartialResults(Bundle results) {
        String text = best(results);
        if (active && !text.isEmpty()) listener.onText(text, false);
    }

    @Override public void onResults(Bundle results) {
        String text = best(results);
        if (active && !text.isEmpty()) listener.onText(text, true);
        end(null);
    }

    @Override public void onError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: end("no-speech"); break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: end("not-allowed"); break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: end("network"); break;
            default: end("aborted");
        }
    }

    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float rmsdB) {}
    @Override public void onBufferReceived(byte[] buffer) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onEvent(int eventType, Bundle params) {}
}
