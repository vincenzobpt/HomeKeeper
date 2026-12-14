# HomeKeeper

App Android per il TCL NXTPAPER (T952K). Quando esci dalla modalità bianco e nero, il telefono rimette sempre il launcher TCL come Home. HomeKeeper rimette subito il launcher scelto nell'app.

## Come funziona

- In bianco e nero la Home diventa `com.tct.book`. Quando torni alla modalità normale, TCL imposta `com.tcl.android.launcher` e ignora la scelta salvata.
- Quando il bianco e nero si attiva, `com.tct.onetouchbooster` (SmartManager di TCL) chiude a forza tutte le app in esecuzione o tra le recenti, compresa l'app Shizuku. Fanno eccezione le app con un servizio di accessibilità attivo, a cui chiude solo i processi in background (`CommSuperUtils.clearRecentApps` / `clearRunningApps`).
- Per questo HomeKeeper ha un servizio di accessibilità, `KeeperService`. Android lo tiene sempre acceso e il cleaner TCL lo salta. Non legge il contenuto dello schermo: guarda solo quale app passa in primo piano.
- Il controllo parte in due casi. Il primo è quando la finestra di un launcher passa in primo piano. Il secondo è quando TCL cambia una di queste impostazioni: `secure/tct_ink_mode_paper_activated`, `system/last_default_launcher`, `global/record_last_mode_change`.
- Se la Home non è né il launcher scelto né `com.tct.book`, l'app esegue `cmd role add-role-holder android.app.role.HOME <launcher>`. Dopo 2,5 s ricontrolla, e prova fino a 3 volte.
- I comandi arrivano direttamente al server di Shizuku (`Shizuku.newProcess`, privato, chiamato per riflessione). Non uso un user service perché per avviarlo serve l'app Shizuku, e il cleaner TCL la chiude a forza (`provider is null`).
- Dopo il ripristino TCL lascia la propria Home sullo schermo. Per circa 6 s l'app legge l'activity in primo piano (`dumpsys window`, riga `mFocusedApp`). Se è la Home di un altro launcher, lancia l'intent HOME dalla shell (`am start -a MAIN -c HOME`), che apre il launcher scelto. Su questo TCL `performGlobalAction(GLOBAL_ACTION_HOME)` restituisce false: l'app lo prova comunque, poi usa la shell.
- L'elenco dei launcher viene riletto prima di ogni controllo. Il servizio può ripartire mentre il telefono è in bianco e nero, e in quel momento l'elenco può essere incompleto.
- Il risparmio energetico di TCL (`NormalPowerSaveManager`, "stop black app") chiude le app a schermo spento, e una chiusura forzata spegne il servizio di accessibilità. Le app in `system/recents_task_locked_state` (lucchetto nelle recenti) sono escluse. HomeKeeper si aggiunge a quella lista e, quando la apri, riaccende l'accessibilità tramite Shizuku.
- Il launcher TCL non va disattivato: con la navigazione a gesti è lui a fornire la schermata delle app recenti.
- Il registro di sistema (`adb logcat -s HomeKeeper`) mostra ogni controllo dello schermo.

## Requisiti

- Shizuku in esecuzione, con il permesso concesso a HomeKeeper. Sul TCL c'è il fork thedjchi: attiva "Start on boot", altrimenti dopo ogni riavvio va riavviato a mano.
- Il servizio di accessibilità attivo. Il pulsante "Turn on" lo accende tramite Shizuku; se Shizuku non è pronto, apre le impostazioni Accessibilità.
- L'APK va installato via adb, non da Files: Play Protect blocca le app con un servizio di accessibilità installate da file.

## Build

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew assembleRelease
```

La firma si fa sul Mac con la chiave in `signing/` (password in `signing/keystore.properties`). La chiave non va mai persa: senza di lei un aggiornamento richiede di disinstallare l'app, e si perde il permesso di Shizuku.

```bash
BT=$ANDROID_HOME/build-tools/36.1.0
$BT/zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/aligned.apk
$BT/apksigner sign --ks signing/homekeeper.jks --ks-key-alias homekeeper --out dist/HomeKeeper-<versione>.apk /tmp/aligned.apk
```

L'icona nasce da `design/icon.svg`. Le stesse forme sono in `app/src/main/res/drawable/ic_launcher_*.xml`.

## Licenza

Copyright (C) 2026 Vincenzo Buonomano. Distribuito sotto [GNU GPL-3.0](LICENSE), con un termine aggiuntivo (sezione 7(b)) descritto in [NOTICE](NOTICE). Chi distribuisce HomeKeeper o un'opera derivata deve conservare la dicitura "Based on HomeKeeper by Vincenzo Buonomano — https://github.com/vincenzobpt/HomeKeeper". La dicitura va nella documentazione e, se c'è, nella schermata delle informazioni o dei crediti.
