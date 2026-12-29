/* Chargé uniquement dans l'application Android, avant le script de la page.
   Remplace les API vocales de Chrome, absentes d'une WebView, par celles de la tablette. */
(() => {
  const N = window.NovaNative;
  let rec = null, current = null, count = 0;

  class SpeechRecognition {
    start() { rec = this; N.startListening(); }
    stop() { N.stopListening(); }
    abort() { N.cancelListening(); }
  }
  class SpeechSynthesisUtterance { constructor(text) { this.text = text; this.rate = 1; } }

  const synth = {
    onvoiceschanged: null,
    get speaking() { return !!current; },
    getVoices: () => JSON.parse(N.voices()).map(name => ({ name, lang: 'fr-FR' })),
    speak(u) { u.id = 'u' + ++count; current = u; N.speak(u.id, u.text, u.rate, u.voice ? u.voice.name : ''); },
    cancel() { current = null; N.stopSpeaking(); }
  };
  const define = (k, value) => Object.defineProperty(window, k, { value, configurable: true, writable: true });
  define('SpeechRecognition', SpeechRecognition);
  define('SpeechSynthesisUtterance', SpeechSynthesisUtterance);
  define('speechSynthesis', synth);

  /* Phrase dictée au bouton flottant que la tablette laisse à la page (météo, notes, calculs…). */
  function takePhrase() {
    const start = document.getElementById('startBtn');
    if (!window.NOVA || (start && start.hidden)) return setTimeout(takePhrase, 300);
    const phrase = N.takePhrase();
    if (!phrase) return;
    if (start) start.click();
    setTimeout(() => window.NOVA.run(phrase), start ? 300 : 0);
  }

  const RIGHTS = { mic: 'Micro', navigation: 'Navigation (accessibilité)', brightness: 'Luminosité' };
  function rights() {
    const box = document.getElementById('rights');
    if (!box) return;
    box.replaceChildren(...Object.entries(RIGHTS).map(([key, label]) => {
      const row = document.createElement('div'), name = document.createElement('span'), b = document.createElement('button');
      row.className = 'row'; row.style.alignItems = 'center';
      name.textContent = label;
      b.type = 'button'; b.className = 'btn'; b.style.height = '40px';
      b.textContent = N.allowed(key) ? 'Autorisé' : 'Autoriser';
      b.onclick = () => N.openPermission(key);
      row.append(name, b);
      return row;
    }));
  }

  function routines(message) {
    const box = document.getElementById('routines');
    if (!box) return;
    const rows = Object.entries(JSON.parse(N.routines())).map(([name, actions]) => {
      const row = document.createElement('div'), text = document.createElement('span'), b = document.createElement('button');
      row.className = 'row'; row.style.alignItems = 'center';
      text.textContent = `« ${name} » : ${actions}`;
      b.type = 'button'; b.className = 'btn'; b.style.height = '40px'; b.textContent = '×';
      b.setAttribute('aria-label', 'Supprimer la routine ' + name);
      b.onclick = () => routines(N.deleteRoutine(name));
      row.append(text, b);
      return row;
    });
    document.getElementById('routineMsg').textContent = message || '';
    box.replaceChildren(...rows);
  }

  window.novaEvent = (type, value) => {
    const u = current && current.id === value ? current : null;
    switch (type) {
      case 'recStart': rec?.onstart?.(); break;
      case 'recText': rec?.onresult?.({ results: [Object.assign([{ transcript: value.text }], { isFinal: value.final })] }); break;
      case 'recEnd': if (value) rec?.onerror?.({ error: value }); rec?.onend?.(); break;
      case 'ttsStart': u?.onstart?.(); break;
      case 'ttsWord': u?.onboundary?.(); break;
      case 'ttsEnd': if (u) { current = null; u.onend?.(); } break;
      case 'voices': synth.onvoiceschanged?.(); break;
      case 'say': window.NOVA?.say(value); break;
      case 'resume': rights(); takePhrase(); break;
    }
  };

  addEventListener('DOMContentLoaded', () => {
    document.getElementById('fsBtn').hidden = true; // l'application est toujours en plein écran
    const box = document.createElement('div');
    box.innerHTML = '<label>Autorisations de la tablette</label><div id="rights"></div>'
      + '<label>Mes routines</label><div id="routines"></div>'
      + '<label for="rName">Quand je dis…</label><input id="rName" placeholder="ex : cinéma">'
      + '<label for="rDo">NOVA fait…</label><input id="rDo" placeholder="ex : luminosité à 20 puis ouvre Netflix">'
      + '<div id="routineMsg" role="status" style="color:var(--gold);margin-top:6px"></div>'
      + '<button type="button" class="btn" id="rAdd" style="margin-top:8px">Ajouter la routine</button>';
    document.getElementById('setForm').lastElementChild.before(box);
    document.getElementById('rAdd').onclick = () => {
      const name = document.getElementById('rName'), actions = document.getElementById('rDo');
      routines(N.saveRoutine(name.value, actions.value));
    };
    document.getElementById('setBtn').addEventListener('click', () => { rights(); routines(); });
    rights();
    takePhrase();
  });
})();
