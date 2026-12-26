# TailDeck für Android

Android-App (ab Android 12) zum Bedienen eines Tailscale-Netzwerks. Die offizielle Tailscale-App bleibt für die VPN-Verbindung installiert.

Bauen: `sdk.dir` in `local.properties` setzen, dann `gradle :app:assembleRelease`. Tests: `gradle :app:testDebugUnitTest`.

`release.jks` und `keystore.properties` gut aufbewahren und nicht veröffentlichen: Nur damit signierte Versionen lassen sich als Update installieren.

Schrift: Chivo, SIL Open Font License (siehe `licenses/`).
