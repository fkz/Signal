# Signal Teilen für Android

Persönlicher Patch-Satz für [Signal Android](https://github.com/signalapp/Signal-Android). Das Repository enthält die Änderungen, die festgelegte Basis und die Build-Automatisierung. Es enthält keinen Signal-Quellbaum, keinen privaten Schlüssel und keine APK. Inoffizieller Fork für ARM64, mit den produktiven Signal-Servern.

## Was wird gebaut?

- Der erste Patch ergänzt „Teilen“ für einzelne Anhänge im Chat. Sprachnachrichten und Fotos lassen sich direkt an eine andere App übergeben. Einmalansichten und Alben sind ausgeschlossen.
- Der zweite Patch setzt für die GitHub-Variante die App-ID und den Android-Kontotyp auf `io.github.fkz.signal`. Im Launcher steht „Signal Teilen“. Die App hat einen eigenen Datenspeicher. Sie aktualisiert weder das Original noch die bisherige Test-App mit der Endung `.teilentest`.
- Der dritte Patch prüft die SHA-256-Summe der Gradle-Distribution. Beim Wechsel der Gradle-Version den Patch mit der neuen offiziellen Prüfsumme aktualisieren.
- Verwende zum Testen eine separate Nummer. Eine erneute Registrierung mit deiner aktiven Nummer kann das bisherige Hauptgerät abmelden. Eine andere App-ID ändert daran nichts.

## GitHub Actions

Unter **Actions → Signal Teilen ARM64 → Run workflow** den Branch `main` wählen. Den Haken für die Signatur zunächst auslassen. Pushes auf main und Pull Requests nach main laufen ebenfalls ohne Signaturschlüssel. Nach dem Build liegt unter **Artifacts → unsigned-arm64** die Datei `unsigned.apk`. Vor der Installation muss sie signiert werden.

Für einen signierten Build nach der Einrichtung **Run workflow** mit aktiviertem Haken ausführen. Nach dem Build den Commit und Workflow prüfen und unter **Review deployments** die Umgebung **signing** freigeben. Nur dieser manuelle Lauf auf main startet den zweiten Job. Er läuft auf einem frischen Runner ohne Checkout und ohne Gradle. Er prüft die übertragene Prüfsumme, App-ID, Ausrichtung und nach dem Signieren den Zertifikatsfingerabdruck. Das Artefakt **Signal-Teilen-arm64** enthält die installierbare APK und SHA256SUMS. Das Archiv entpacken und die APK öffnen. Es werden keine öffentlichen Releases oder automatischen App-Updates erzeugt.

## Einmalig einen eigenen Schlüssel erzeugen

Nur lokal auf deinem Rechner mit JDK 21 ausführen. Der folgende Befehl fragt das Passwort interaktiv ab. Bei NixOS stellt `nix-shell -p jdk21 gh` die Werkzeuge bereit.

```bash
umask 077
mkdir -p "$HOME/.local/share/fkz-signing"
KS="$HOME/.local/share/fkz-signing/signal.p12"
keytool -genkeypair -storetype PKCS12 -keystore "$KS" -alias fkz \
  -keyalg RSA -keysize 4096 -validity 12000 -dname 'CN=FKZ Android'
keytool -list -v -keystore "$KS" -alias fkz
```

Sichere die P12-Datei verschlüsselt an einem zweiten Ort und verwahre das Passwort im Passwortmanager. Behalte für alle Updates denselben Schlüssel. Der Alias ist `fkz`, der Schlüssel verwendet dasselbe Passwort wie die Datei. Keystore, Passwort und Base64-Text gehören weder in Git noch in Chat, Issues oder Build-Logs. GitHub Secrets ersetzen kein Backup.

### Option A – ausschließlich lokal signieren

Diese Option hält den Schlüssel auch von GitHub fern. Das unsignierte Artefakt entpacken. Mit Android Build Tools 36.0.0 unter ANDROID_HOME und JDK 21 ausführen.

```bash
scripts/sign-local.sh /pfad/zu/unsigned.apk "$KS"
```

Den ausgegebenen SHA-256-Fingerabdruck des Zertifikats mit dem eigenen vergleichen. Für spätere Builds die vorherige Ausgabedatei zuerst verschieben.

### Option B – signieren mit GitHub Actions

Wer Workflows im Repository verändern darf, könnte sie zum Auslesen von Secrets oder zum Signieren anderer APKs verwenden. Ein separater Job schützt vor dem direkten Zugriff des Gradle-Builds, aber nicht vor bösartigen Änderungen der Workflow-Datei. Beschränke Schreibrechte, prüfe Änderungen an Workflows und entziehe Integrationen mit Schreibrechten bei Bedarf vor dem Einrichten der Secrets den Zugriff. Bei strenger Trennung Option A wählen.

Wenn du GitHub für die Signatur nutzen willst, zuerst mit `gh auth login` anmelden. Im lokalen Terminal den richtigen Eigentümer prüfen und dann die folgenden Befehle in derselben Bash-Sitzung wie oben ausführen. Der letzte Befehl fragt das Keystore-Passwort verdeckt ab.

```bash
REPO=fkz/Signal
gh repo view "$REPO" --json nameWithOwner,visibility
set -o pipefail
CERT=$(keytool -exportcert -alias fkz -keystore "$KS" | sha256sum | cut -d' ' -f1) &&
  gh variable set FKZ_CERT_SHA256 --repo "$REPO" --body "$CERT"
base64 -w0 "$KS" | gh secret set --env signing FKZ_KEYSTORE_B64 --repo "$REPO"
gh secret set --env signing FKZ_STORE_PASSWORD --repo "$REPO"
```

`FKZ_CERT_SHA256` ist eine öffentliche Actions-Variable mit 64 kleinen Hexadezimalzeichen. Die beiden anderen Werte sind Secrets der Umgebung `signing`. Base64 ist eine Kodierung und bietet keinen Schutz. Der Workflow liest die Secrets ausschließlich im Signierschritt.

## Auf eine neue Basis wechseln

Die drei Zeilen in [upstream.lock](upstream.lock) enthalten den Signal-Tag, die vollständige Commit-ID des Tags und die eigene Revision von 1 bis 99. Die erste Basis ist [v8.39.2](https://github.com/signalapp/Signal-Android/releases/tag/v8.39.2) bei [a012ce59](https://github.com/signalapp/Signal-Android/commit/a012ce59ad3838d4fa90c0e899cf4c59774abb6f). Bei annotierten Tags die Commit-ID mit `git rev-parse 'v8.39.2^{commit}'` ermitteln.

1. Bei Änderungen auf gleicher Basis die dritte Zeile erhöhen. Auf einer neuen Basis kann sie bei 1 beginnen, wenn der neue versionCode größer ist. Er berechnet sich als Signal canonicalVersionCode × 100 + Revision.
2. Die Patches in lexikografischer Reihenfolge prüfen. Ein geänderter Tag, ein abweichender Versionsname oder ein Patch-Konflikt stoppt den Build. Patches bei Bedarf im frischen Checkout aktualisieren. Nur die Patch-Dateien und die Pin-Datei committen.
3. Das Artefakt und den versionCode prüfen, bevor du die nächste Version mit demselben Zertifikat signierst. Für installierte Versionen regelmäßig einen aktuellen Signal-Tag einpflegen.

## Lokal nachbauen

Linux mit Bash, git, JDK 21, ANDROID_HOME, SDK-Plattform 37.0, Build Tools 36.0.0 und NDK 28.0.13004108. Der Build benötigt mehrere GB RAM und freien Speicher. Der Workflow nutzt Signals Gradle-Wrapper und die Variante githubProdRelease. Das ist ein modifizierter Build, kein Vergleich mit der offiziellen Signal-APK.

```bash
scripts/prepare.sh
scripts/build.sh
```

`work/` ist ein separater Git-Checkout und bleibt lokal. Vor einem erneuten Prepare diesen Ordner verschieben. `out/` enthält die unsignierte APK und Prüfberichte. Falls mehr RAM verfügbar ist, kann z. B. `BUILD_HEAP_MB=6100 scripts/build.sh` verwendet werden.

Der Signal-Quellcode steht unter AGPL-3.0. Die Patches stehen unter AGPL-3.0-only. Bei Weitergabe die Lizenz und den zugehörigen vollständigen Quellcode berücksichtigen. Siehe [Signal-Lizenz](https://github.com/signalapp/Signal-Android/blob/v8.39.2/LICENSE).
