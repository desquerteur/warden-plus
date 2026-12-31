# Releasing Warden+

## Signing boundary — 0.6.0

Use the existing release keystore, **not** the key generation script below. Verify the signed
APK with `apksigner verify --verbose --print-certs` before publishing. Certificate SHA-256:

- 0.6.0 onwards: `2da1d13ea6ec2046f90b6cfddc48aadab68e0df9eb91fe0a422093df214fbc4f`
- Through 0.5.2: `6f9dbf72687dd6905f9bfc776a2e6eaf8f405d63544bfe182d8fcee672ca9767`

**Coming from 0.5.2 or earlier? Do not uninstall yet.** The signing key changed in 0.6.0.
Android cannot install this version over the old one. Uninstalling deletes local data, and
0.5.2 has no export. Record your rules and settings separately and verify the copy first.
A one-time reinstall is required; device admin or uninstall protection may prevent removal.
Do not start if you cannot safely remove the old installation. Re-enable permissions and
configure protection again after checking the restored list.

For local releases use the four signing environment variables listed below. Run
`gradlew testDebugUnitTest` and `gradlew assembleRelease` separately. Verify version,
package, APK digest and certificate before attaching the signed APK to the tagged release.
Do not use automated publishing until its signing credentials match the new certificate.
The following initial key setup applies to **new independent forks only**.

## Deutsch

Neue Versionen baut GitHub automatisch. Die App findet sie über **Einstellungen → Updates → Check for updates**.
Alle Versionen müssen mit **demselben Schlüssel** signiert sein, sonst lassen sich Updates nicht installieren.

### Einmalig: Schlüssel anlegen

1. Im Projektordner in PowerShell ausführen:

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\create-signing-key.ps1
   ```

   Das Skript legt an (Passwörter werden nicht angezeigt):
   - `%USERPROFILE%\.warden-plus\release.jks` – der Schlüssel
   - `keystore.properties` im Projektordner – damit lokale Release-Builds signiert werden
   - `%USERPROFILE%\.warden-plus\github-secrets.txt` – die Werte für GitHub

2. **Sicherung:** Den Ordner `%USERPROFILE%\.warden-plus` sicher aufbewahren (z. B. Passwort-Manager,
   verschlüsselter USB-Stick). Ist der Schlüssel weg, kann die installierte App nie wieder aktualisiert werden.
   `release.jks`, `keystore.properties` und `github-secrets.txt` niemals teilen oder committen.

3. Auf GitHub im Repository: **Settings → Secrets and variables → Actions → New repository secret**.
   Die vier Einträge aus `github-secrets.txt` anlegen (Name = erste Zeile, Wert = Zeile darunter):
   `WARDEN_KEYSTORE_BASE64`, `WARDEN_KEYSTORE_PASSWORD`, `WARDEN_KEY_ALIAS`, `WARDEN_KEY_PASSWORD`.
   Danach `github-secrets.txt` löschen (der Schlüssel selbst bleibt in `release.jks`).

### Neue Version veröffentlichen

```bash
git tag v0.2.0
git push origin v0.2.0
```

Oder auf GitHub: **Actions → Release → Run workflow** und die Version (z. B. `0.2.0`) eingeben.

Der Workflow testet, baut die signierte APK und hängt sie als `warden-plus-0.2.0.apk` an das Release an.
Versionen haben immer die Form `MAJOR.MINOR.PATCH`; MINOR und PATCH gehen bis 99
(versionCode = major·10000 + minor·100 + patch, z. B. 0.2.0 → 200).

### Wichtig für die erste Installation

Eine Debug-Version (selbst gebaut oder aus der CI) ist mit einem anderen Schlüssel signiert.
Wer sie installiert hat, muss sie **einmal deinstallieren** und die Release-APK von GitHub installieren.
Danach funktionieren Updates direkt in der App.

---

## English

1. Run `powershell -ExecutionPolicy Bypass -File scripts\create-signing-key.ps1` once. It creates
   `%USERPROFILE%\.warden-plus\release.jks`, `keystore.properties` (local signing) and
   `%USERPROFILE%\.warden-plus\github-secrets.txt`. Back up `%USERPROFILE%\.warden-plus` – losing the key
   means installed apps can never be updated again.
2. Add the four values from `github-secrets.txt` under **Settings → Secrets and variables → Actions**:
   `WARDEN_KEYSTORE_BASE64`, `WARDEN_KEYSTORE_PASSWORD`, `WARDEN_KEY_ALIAS`, `WARDEN_KEY_PASSWORD`.
3. Release: `git tag v0.2.0 && git push origin v0.2.0` (or **Actions → Release → Run workflow**).
   The workflow runs the unit tests, builds the signed APK and attaches `warden-plus-<version>.apk`
   to a GitHub release. The app's updater (**Settings → Updates**) picks up the latest release.

Debug builds are signed with a different key: uninstall once and install the release APK to get in-app updates.

Local builds: `gradlew assembleDebug` needs no key. `gradlew assembleRelease` uses `keystore.properties`
(or the `WARDEN_KEYSTORE_FILE`, `WARDEN_KEYSTORE_PASSWORD`, `WARDEN_KEY_ALIAS`, `WARDEN_KEY_PASSWORD`
environment variables) and stops with a clear error if they are missing.
`-PversionName=1.2.3 -PversionCode=10203` overrides the version (in PowerShell, quote them:
`'-PversionName=1.2.3'`).
