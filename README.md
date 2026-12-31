# TailDeck

Bedient dein Tailscale-Netzwerk auf Handy und PC: verbinden, Geräte mit IP sehen, Personen einladen, Exit Node wählen, NAS überwachen.
TailDeck ist kein Produkt von Tailscale. Die offizielle Tailscale-App stellt weiterhin die Verbindung her.

- `android/`: App ab Android 12 mit Widgets
- `desktop/`: App für Windows und Linux mit Dashboard

## Installieren

Lade unter **Releases** die `.apk` fürs Handy oder `TailDeck-Setup-….exe` für Windows. Danach aktualisieren sich beide Apps selbst.
Windows warnt beim ersten Start vor einem unbekannten Herausgeber, weil die App nicht kostenpflichtig signiert ist.

Für Personen, Einladungen und das Verwalten von Geräten braucht TailDeck einen Access Token von login.tailscale.com. Er bleibt verschlüsselt auf dem Gerät.

## Am Handy

- **Dienste:** Adressen, die du bei einem Gerät hinterlegst, erscheinen als Kacheln mit Symbol und Zustand. Als Widget liegen sie auf dem Startbildschirm. Ist Tailscale aus, schaltet Antippen es zuerst ein.
- **Unterwegs automatisch einschalten:** Tailscale startet, sobald das Handy das WLAN zuhause verlässt. Android gibt den Namen des WLANs nur mit der Standort-Berechtigung «Immer zulassen» heraus. TailDeck speichert nur diesen Namen auf dem Handy.
- **App-Sperre:** TailDeck öffnet nur mit Fingerabdruck, Gesicht oder PIN. Widgets und Meldungen bleiben sichtbar.

## NAS überwachen

TailDeck zeigt CPU, RAM, Netzwerk, Festplatten, Speicher und Container eines Synology-NAS und meldet Probleme. Container lassen sich starten und stoppen, das NAS neu starten und herunterfahren. Auf dem NAS muss dafür nichts installiert werden.
Nötig ist ein DSM-Konto aus der Gruppe «administrators», denn nur diese dürfen die Auslastung sehen. Das Passwort bleibt verschlüsselt auf dem Gerät, und TailDeck spricht mit dem NAS nur durch den Tailscale-Tunnel.
Das Widget am Handy erneuert sich alle 5 Sekunden, solange der Bildschirm an ist und Tailscale verbunden. Mit dem Widget meldet das Handy Probleme sofort, sonst prüft es etwa alle 15 Minuten.

## Neue Version veröffentlichen

Nummer in `VERSION` erhöhen und auf `main` pushen. GitHub testet und baut dann beide Apps und veröffentlicht den Release selbst. Ohne neue Nummer wird nur getestet.

Nötig sind die Secrets `ANDROID_KEYSTORE` (Datei `release.jks` als Base64) und `ANDROID_KEYSTORE_PASSWORD`. Ohne denselben Schlüssel lehnt Android Updates ab.

Schriften: Chivo und Geist, beide unter der SIL Open Font License.
