# GeoOverlay

Overlay Android flottante e trasparente con due target indipendenti e un motore di proiezione geometrica in tempo reale.

## Compilare

1. Apri la cartella GeoOverlay in Android Studio o AndroidIDE.
2. Lascia che Gradle sincronizzi il progetto (AGP 8.6.1, Kotlin 1.9.24, Gradle 8.7, compileSdk 35; JDK 17).
3. Avvia su un dispositivo con Android 8.0 (API 26) o superiore.

Non ci sono dipendenze esterne: solo SDK Android e Canvas.

L'APK viene compilato anche in automatico su GitHub: scheda Actions → ultima esecuzione → artefatto GeoOverlay-debug.

## Uso

1. Tocca **Concedi permesso overlay** e attiva "Mostra sopra altre app".
2. Tocca **Avvia overlay**.
3. Comandi:
   - **Cerchio grande** (punto giallo): target principale, libero in tutta l'area.
   - **Cerchio piccolo** (punto azzurro): target secondario, scorre solo sul perimetro, angoli compresi.
   - **Modalità resize** (⤢ nella barra): compaiono angoli, barrette sui lati e maniglia di spostamento. ✓ Salva, ↺ Annulla. Fuori da questa modalità l'area è bloccata. Verticale e orizzontale hanno ognuno la propria area salvata e ruotando il telefono non viene modificata.
   - **Angoli**: ridimensionano l'area. Le proporzioni restano bloccate se ne hai scelta una.
   - **Lati**: la barretta al centro di un lato sposta solo quel lato (le proporzioni diventano libere).
   - **Maniglie sfalsate**: l'anello collegato a ogni target con una linea tratteggiata lo sposta senza coprirlo col dito.
   - **Maniglia sopra il bordo**: sposta l'area.
   - **Aggancio automatico alle biglie**: tocca o rilascia il target centrale su una biglia: l'overlay sparisce un istante, l'app riconosce la biglia e centra il target. Funziona sulle biglie isolate; con biglie attaccate il target resta dove lo metti.
   - **Barra**:
     - ✥ trascina la barra (un tocco la riduce o la espande)
     - ◉ riduce o espande la barra (maniglie e target restano attivi)
     - ▣ adatta l'area al tavolo riconosciuto sullo schermo
     - ≡ menu rapido: target sponda on/off, numero di sponde, linee verso le buche, aggancio, maniglie
     - ◀ ▶ spostano il target secondario di 1 px (tenendo premuto accelerano)
     - ⚙ apre le impostazioni
     - ✕ chiude l'overlay

## Architettura

    geometry/                    ← matematica pura, nessuna dipendenza Android
      GeometryTypes.kt           Vec2, Bounds, Side, Hit, Segment, TracePath, GeometryResult
      GeometryEngine.kt          perimetro, raycast, intersezioni, riflessioni, traiettorie

    overlay/
      OverlayService.kt          servizio in primo piano, possiede le finestre e collega i componenti
      TargetController.kt        target principale (u,v normalizzati) e secondario (t sul perimetro)
      BoundaryController.kt      area: spostamento, ridimensionamento dagli angoli, proporzioni
      DrawingRenderer.kt         disegno su Canvas: linee, cerchi, ombre, gradienti
      OverlayCanvasView.kt       View trasparente a schermo intero che delega al renderer
      HandleWindow.kt            piccole finestre che ricevono il tocco
      OverlayWindows.kt          LayoutParams comuni
      ControlBar.kt              barra flottante
      SettingsManager.kt         persistenza (SharedPreferences)

    ui/MainActivity.kt           permessi, avvio/arresto, impostazioni live


### Linee calcolate

| Linea | Colore | Definizione |
|---|---|---|
| Diretta | azzurro | segmento dal target principale al target secondario |
| Rimbalzi | arancione | prosegue dal secondario riflettendosi sulle pareti per N rimbalzi |
| Buche | blu scuro | 6 linee dal target principale verso l'imbocco delle 6 buche (angoli e centro dei lati lunghi), segnato da pallini; la posizione si regola nelle impostazioni |

- Il riflesso è speculare: un impatto su un lato verticale inverte la componente x della direzione, uno su un lato orizzontale la componente y. Un impatto esattamente su un angolo le inverte entrambe.
- Il target secondario è memorizzato come parametro t ∈ [0,1) lungo il perimetro, in senso orario a partire dall'angolo in alto a sinistra.
- Il target principale è memorizzato come (u, v) relativi all'area: la sua posizione resta esatta anche quando l'area viene spostata o ridimensionata.

### Gestione del tocco

- La finestra di disegno ha FLAG_NOT_TOUCHABLE e alpha = 0.8, il valore massimo che da Android 12 lascia passare il tocco. Il tocco arriva sempre all'app sottostante.
- Solo le zone attorno ai target, agli angoli, alla maniglia e alla barra intercettano il tocco.
- Con i controlli nascosti anche queste zone diventano non toccabili. Restano visibili solo le linee e la barra ridotta.
- Il trascinamento è relativo (il target non salta sotto il dito) e scalato dalla "sensibilità", per posizionamenti fini.

## GeoOverlay Advanced (1.1)

### Aggiornamenti
- Motore fisico 2D (`geometry/PhysicsEngine.kt`): urto obliquo tra biglie, restituzione, trasferimento tangenziale dell'effetto, attrito, rimbalzi con perdita di energia e cattura nelle buche.
- Parametri fisici salvati in modo persistente: restituzione biglia, spin e restituzione delle sponde.
- Rilevamento buche configurabile. Le sei posizioni geometriche e le linee guida erano già presenti; il nuovo motore può verificare la cattura rispetto ai punti buca.
- Interfaccia Dark Premium: palette selezionabile (viola, ciano, verde, ambra), opacità regolabile e modalità minimalista.
- Calibrazione automatica: mantiene il riconoscimento del tavolo tramite `TableDetector` e la funzione di adattamento area della barra flottante.
- Impostazioni persistenti tramite SharedPreferences.
- SDK target aggiornato ad Android 15 (API 35); Android 16 mantiene la compatibilità Android prevista dalla piattaforma per le app API 35.

### Nota sulla simulazione
Il motore fisico è una simulazione 2D deterministica pronta per essere alimentata con posizione, velocità e spin delle biglie. La versione attuale non ricava ancora automaticamente velocità, punto d'impatto e rotazione dalla scena del gioco: il rilevatore video esistente riconosce le biglie per l'aggancio e il tavolo per la calibrazione, ma non esegue un tracking continuo multi-biglia. I parametri fisici sono salvati nell'app e il motore è coperto da test unitari.

### Build
Apri la cartella `GeoOverlay` in Android Studio con Gradle 8.7 e Android Gradle Plugin 8.6.1; è richiesto Android SDK 35.


## Advanced 1.2 — revisione
- Menu rapido con modalità minimalista, ripristino aspetto indipendente dall'area, maniglie nuovamente disponibili durante il ridimensionamento.
- Gestione degli inset Android 15, richiesta di cattura dello schermo intero da Android 14, protezione da callback obsoleti dopo arresto o rotazione e da richieste sovrapposte.
- Motore fisico sperimentale: validazione input, cattura delle buche lungo un segmento, arresto dopo la cattura, campionamento delle curve, limiti coerenti con il raggio. Non collegato alle traiettorie live: non stima velocità, punto d'impatto o spin reali. Nessun Smart Aim aggiunto.
- Gradle Wrapper 8.7, test prima della compilazione, verifica ZIP e firma APK, artefatto GitHub Actions. Pubblicazione automatica della release ripristinata.
- Non include modalità allenamento.

### Firma e aggiornamento di una installazione precedente
La chiave di firma originale e la configurazione originale sono conservate per mantenere la compatibilità con le installazioni precedenti firmate con la stessa chiave. Attenzione: la chiave e la configurazione di firma originali sono presenti nel progetto; non considerarle riservate se sono state pubblicate in un repository pubblico. Non è stata generata una nuova chiave.

La compilazione Android e la pubblicazione GitHub non sono state eseguite per questa revisione.


## Advanced 1.3 — revisione di stabilità

- Tre profili locali di aspetto (colore, opacità, spessore, coordinate e minimal), senza alterare la calibrazione.
- Scheda selezionata ripristinata dopo la ricreazione dell'Activity.
- Pulizia delle finestre anche dopo avvio parziale, gestione delle eccezioni di avvio e rilascio del callback MediaProjection.
- Validazione dei valori numerici di preferenza e protezione da build concorrenti sullo stesso ramo.
- Firma originale, impostazioni, codice preesistente e release automatica mantenuti.
- Nessuna modalità allenamento. Il motore fisico resta sperimentale, non collegato alla mira live.
- Compilazione Android da verificare su GitHub Actions; le modifiche Android non sono state collaudate su dispositivo.

## Advanced 1.4 — analisi su richiesta

- Menu rapido: scegli manualmente il gruppo e premi Smart Aim · Scansiona. Le circonferenze indicano le biglie rilevate (verde intere, ambra strisce, bianco bianca, grigio nera/incerta).
- Il riconoscimento si basa sui colori e sulla circolarità; non è garantito per tutti i tavoli, skin e biglie sovrapposte. Le biglie incerte non vengono selezionate come bersagli.
- Stima geometrica dei tiri diretti, ghost ball e ostacoli rilevati, senza inviare tocchi o muovere la stecca. Le linee fisiche dopo l'impatto usano forza, restituzione, spin, sponde e buche dalle impostazioni. Non simulano tutte le collisioni successive con altre biglie.
- L'analisi è una fotografia istantanea, non tracking continuo, e si cancella dopo 15 secondi o con Cancella analisi. Ripetere se le biglie si muovono.
- Il gruppo del giocatore non viene dedotto dal gioco; va scelto manualmente. Nessuna modalità allenamento.
