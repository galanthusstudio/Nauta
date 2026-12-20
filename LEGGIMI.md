# Dritto
Navigatore Android leggero e gratuito: scrivi l'indirizzo, ti porta per la strada giusta. Niente traffico, segnalazioni, account o pubblicità.

- Mappa: MapLibre + OpenFreeMap. Ricerca: Photon. Percorsi: Valhalla (FOSSGIS), con OSRM di riserva. Dati OpenStreetMap.
- `Core.kt`: motore di guida (aggancio alla strada, voce, fuori strada). `Api.kt`: servizi. `Hub.kt`: stato. `Ui.kt`/`MapPane.kt`: schermate.
- Ogni push su `main` compila, fa una guida simulata sull'emulatore e pubblica l'APK in Releases → latest.

I server FOSSGIS sono di volontari: massimo 1 richiesta al secondo, va bene per uso personale. Per pubblicare l'app a molti utenti serve un proprio server Valhalla.
