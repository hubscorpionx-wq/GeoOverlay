# GeoOverlay

Overlay Android flottante e trasparente con due target indipendenti e un motore di proiezione geometrica in tempo reale.

## Compilare

1. Apri la cartella GeoOverlay in Android Studio o AndroidIDE.
2. Lascia che Gradle sincronizzi il progetto (AGP 8.2.2, Kotlin 1.9.22, Gradle 8.2.1, compileSdk 34).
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
   - **Lente di ingrandimento**: mentre trascini un target, in un angolo compare la zona attorno al target ingrandita con un mirino al centro. All'avvio Android chiede il permesso di registrazione schermo: scegli "Schermo intero". Si disattiva nelle impostazioni.
   - **Barra**:
     - ✥ trascina la barra (un tocco la riduce o la espande)
     - ◉ riduce o espande la barra (maniglie e target restano attivi)
     - ▣ adatta l'area al tavolo riconosciuto sullo schermo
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
