# TailDeck

Bedient dein Tailscale-Netzwerk auf Handy und PC: verbinden, Geräte mit IP sehen, Personen einladen, Exit Node wählen.
TailDeck ist kein Produkt von Tailscale. Die offizielle Tailscale-App stellt weiterhin die Verbindung her.

- `android/`: App ab Android 12 mit Widgets
- `desktop/`: App für Windows und Linux mit Dashboard

## Installieren

Lade unter **Releases** die `.apk` fürs Handy oder `TailDeck-Setup-….exe` für Windows. Danach aktualisieren sich beide Apps selbst.
Windows warnt beim ersten Start vor einem unbekannten Herausgeber, weil die App nicht kostenpflichtig signiert ist.

Für Personen, Einladungen und das Verwalten von Geräten braucht TailDeck einen Access Token von login.tailscale.com. Er bleibt verschlüsselt auf dem Gerät.

## Neue Version veröffentlichen

1. Nummer in `VERSION` erhöhen und committen
2. Tag setzen und pushen: `git tag v1.3.0 && git push origin v1.3.0`

GitHub testet, baut und veröffentlicht dann alles. Nötig sind die Secrets `ANDROID_KEYSTORE` (Datei `release.jks` als Base64) und `ANDROID_KEYSTORE_PASSWORD`. Ohne denselben Schlüssel lehnt Android Updates ab.

Schriften: Chivo und Geist, beide unter der SIL Open Font License.
