# Matrix Launcher

Launcher per autoradio Android con Android Auto e CarPlay senza fili, di InsideMatrixDEV.

| | |
|---|---|
| ![Mosaico](docs/mosaico.png) | ![Strumenti in AMOLED](docs/strumenti-amoled.png) |
| ![Rally](docs/rally.png) | ![Impostazioni](docs/impostazioni.png) |

## Cosa fa

- Nove interfacce con anteprima, fatte di blocchi che si spostano e si ridimensionano
- Dieci temi in versione chiara, scura e AMOLED, con cambio automatico a orario o con alba e tramonto
- Mappa OpenStreetMap nascosta, in una parte dello schermo o a schermo intero
- Velocità in cinque stili, computer di viaggio, bussola, avviso di velocità, limiti della strada da OpenStreetMap
- Svolte di Android Auto nella schermata principale
- Dati dell'auto via OBD2 (ELM327 Bluetooth, Bluetooth LE o Wi-Fi), avvisi e diagnosi con codici spiegati in italiano
- Tasti del volante personalizzabili, anche con pressione lunga
- Vista dall'alto con quattro telecamere, se Android le vede. La calibrazione trova da sola quattro quadrati a terra, corregge gli errori di posa e dice quanto è precisa. C'è una demo per provarla senza auto
- Profilo pronto per le autoradio K706
- Widget delle app installate, pacchetti di icone, maschere, sfondi normali e animati
- Android Auto wireless con collegamento automatico; CarPlay wireless con un certificato MFi proprio
- Mappa e aggiornamenti scaricati tramite il telefono durante Android Auto
- Aggiornamenti dentro l'app

## Installazione

Scarica l'APK dalle [Releases](https://github.com/MounirHero/MatrixLauncher/releases/latest) e installalo sull'autoradio (Android 6 o successivo). Al primo avvio scegli "L'autoradio".

Per usare i dati del telefono installa lo stesso APK anche lì e scegli "Il mio telefono".

### Android Auto col telefono bloccato

Sul telefono, nelle impostazioni di Android Auto, attiva "Avvia Android Auto quando è bloccato". Il primo collegamento va fatto col telefono sbloccato.

## Compilare

Servono JDK 17 o successivo, Android SDK 36 e NDK 29.0.14206865.

```
./gradlew :app:assembleGithubRelease
```

## Sicurezza e privacy

- Il ponte sul telefono risponde solo alla rete locale e fornisce solo tasselli della mappa, limiti di velocità e versioni di questa app.
- I limiti si chiedono a overpass-api.de per riquadri di circa un chilometro, che restano salvati sull'autoradio. Si spengono in "Velocità e mappa".
- Il servizio di accessibilità riceve solo i tasti e non può leggere lo schermo.
- I dati OBD2 e il telaio restano sull'autoradio. L'app legge soltanto, tranne "Cancella codici", che chiede conferma.
- Un aggiornamento viene installato solo se l'impronta, la firma e il numero di versione sono giusti.
- Delle notifiche viene letta solo quella di navigazione di Google Maps.

## Licenza e crediti

Codice sotto [AGPL-3.0](LICENSE). Il ricevitore viene da [Open Headunit](https://github.com/andreknieriem/open-headunit) di André Knieriem, basato sul progetto di Michael Reid; il supporto CarPlay si basa su [LIVI](https://github.com/f-io/LIVI). Il launcher è in `app/src/main/java/com/insidematrix/launcher`; il resto è Open Headunit con modifiche del dicembre 2026. La sua documentazione è in [docs](docs/OPEN_HEADUNIT_README.md).

Mappa © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

Progetto indipendente, non affiliato a Google o Apple. Collega e regola il telefono solo a veicolo fermo.
