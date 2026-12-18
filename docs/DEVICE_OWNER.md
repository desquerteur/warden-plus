# Maximaler Schutz: Warden+ als Device Owner

*English summary at the end.*

Normalerweise kann man eine Sperr-App mit ein paar Tipps aushebeln: Bedienungshilfe ausschalten,
„Beenden erzwingen“, VPN trennen, Uhrzeit verstellen, abgesicherter Modus. Als **Device Owner**
(„Geräteeigentümer“) bekommt Warden+ von Android selbst die Rechte, das zu verhindern – ohne Root.

Das ist ein **Experten-Modus** und braucht einmal einen Windows-PC mit USB-Kabel. Nimm dir in Ruhe
Zeit: Der Befehl selbst dauert Sekunden, das Sichern, Abmelden und Wiederanmelden deutlich länger.

> **Stand 17.12.2026 (Warden+ 0.5.1):** Einrichten, alle Regeln, Update und Entfernen sind im
> Emulator (Android 14, ohne Konten) getestet. Auf einem echten Samsung mit Konten noch **nicht**.
> Die Samsung-Schritte folgen Samsungs Hilfeseiten; Menünamen können je nach One UI abweichen.

> **Es gibt immer einen Rückweg.** In Warden+ unter *Settings → Protection → Maximum protection →
> Remove device owner* wird alles wieder entfernt – höchstens nach 24 Stunden Wartezeit, auch wenn
> du die PIN vergessen hast. Einen Werksreset brauchst du dafür nicht.

## Was du brauchst

- Dein Handy mit installiertem Warden+ (einmal geöffnet).
- Einen Windows-PC und ein USB-Kabel, das Daten überträgt (nicht nur ein Ladekabel).
- Deine Passwörter für Google- und Samsung-Konto (du meldest dich kurz ab und wieder an).
- Ein zweites Gerät (PC, Tablet), auf dem du Passwörter und Bestätigungscodes zur Hand hast.

## Schritt 1: USB-Debugging einschalten

1. **Einstellungen → Telefoninfo → Softwareinformationen** öffnen.
2. **7× auf „Buildnummer“ tippen**, bis „Entwicklermodus wurde aktiviert“ erscheint
   (evtl. PIN eingeben).
3. **Einstellungen → Entwickleroptionen** (ganz unten) → **USB-Debugging** einschalten.
4. **Nur Samsung (One UI 6 und neuer):** **Einstellungen → Sicherheit und Datenschutz →
   Automatische Blockierung** (*Auto Blocker*) **ausschalten** – sonst blockiert das Handy alle
   Befehle über USB. Nach der Einrichtung kannst du sie wieder einschalten (Schritt 6).

## Schritt 2: ADB auf den PC holen

1. Die **„SDK Platform-Tools for Windows“** direkt bei Google herunterladen:
   <https://developer.android.com/tools/releases/platform-tools>
2. Die ZIP-Datei entpacken, z. B. nach `C:\platform-tools`.
3. Handy anschließen. Auf dem Handy erscheint **„USB-Debugging zulassen?“** → **Zulassen**
   (Haken bei „Von diesem Computer immer zulassen“ ist praktisch).

## Schritt 3: Vor dem Abmelden sichern

Beim Abmelden verschwinden die Daten eines Kontos vom Handy und kommen erst mit dem Anmelden zurück.
Was nie hochgeladen wurde, ist dann weg. Deshalb zuerst, **solange alles noch angemeldet ist**:

1. **Passwörter:** Google- und Samsung-Passwort auf einem **anderen Gerät** ausprobieren. Das
   Samsung-Passwort wird schon beim Abmelden verlangt.
2. **Zweiter Faktor:** Kommt die Bestätigung bei Google oder Samsung nur auf dieses Handy, vorher
   Ersatzcodes speichern oder ein zweites Gerät eintragen. Sonst kommst du nicht mehr hinein.
3. **Synchronisieren:** Konten verwalten → Konto → *Konto synchronisieren*. Danach am PC nachsehen,
   ob die neuesten Fotos, Kontakte und Notizen wirklich da sind.
4. **Samsung Pass:** Mit demselben Samsung-Konto kommen gespeicherte Logins wieder, Fingerabdrücke
   musst du neu registrieren. Wichtige Passwörter trotzdem zusätzlich woanders speichern.
5. **Samsung Wallet / Google Wallet:** Rechne damit, Karten neu hinzufügen zu müssen. Nimm für den
   Tag eine echte Karte mit.
6. **WhatsApp, Telegram, Signal:** In der App ein Chat-Backup machen.
7. **Sicherer Ordner:** Dateien herausholen: im Sicheren Ordner *Eigene Dateien* → Datei halten →
   *Mehr* → *Aus Sicherem Ordner verschieben*. Beim Deinstallieren wird alles Übrige gelöscht,
   auch die Apps darin und ihre Daten. Samsung sichert den Sicheren Ordner nicht mehr in der Cloud.

> **Wichtig: Sicherer Ordner und Dual Messenger gehen danach nicht mehr.** Solange Warden+ Device
> Owner ist, verbietet Android neue Profile, und beide sind eigene Profile. Erst nach *Remove device
> owner* lassen sie sich wieder einrichten. Brauchst du einen davon, ist dieser Modus nichts für dich.

## Schritt 4: Alle Konten vorübergehend abmelden

Android erlaubt den Device Owner **nur, wenn kein einziges Konto angemeldet ist**. Das ist eine
Sicherheitsregel von Android, nicht von Warden+. Diese Reihenfolge vermeidet Sackgassen:

1. **Sicherer Ordner:** *Einstellungen → Sicherheit und Datenschutz → Weitere
   Sicherheitseinstellungen → Sicherer Ordner → Weitere Einstellungen → Deinstallieren.* Dort gibt es
   auch die Option, Mediendateien vorher herauszuverschieben.
2. **Dual Messenger** (zweites WhatsApp o. ä.): *Einstellungen → Erweiterte Funktionen →
   Dual Messenger* → ausschalten.
3. Ein **Arbeitsprofil** (Firmen-Apps): dann bitte nicht weitermachen, frag deine IT.
4. **Alle übrigen Konten:** *Einstellungen → Konten und Sicherung → Konten verwalten* → Konto →
   **Konto entfernen**. Dazu zählt alles in der Liste, z. B. Microsoft, Outlook, WhatsApp, Telegram.
   Die Apps danach **nicht öffnen**, manche legen ihr Konto sofort wieder an. Lässt sich eines nicht
   entfernen: Chat-Backup prüfen, App deinstallieren, später neu installieren.
5. **Google-Konto** entfernen (evtl. fragt das Handy nach PIN oder Fingerabdruck).
6. **Samsung-Konto** zuletzt: Konto entfernen → *Abmelden* → Passwort eingeben. Damit ist auch **Find
   My Mobile / Samsung Find** aus: Bis zur neuen Anmeldung kannst du das Handy nicht orten. Mach
   diesen Teil zu Hause.

Welche Konten und Profile noch da sind, sagt dir das Skript: `... set-device-owner.ps1 -CheckOnly`.

## Schritt 5: Warden+ zum Device Owner machen

> **Letzter Halt:** Sind die Daten aus dem Sicheren Ordner und aus Dual Messenger gesichert? Beide musst
> du vorher entfernen, und sie lassen sich erst nach *Remove device owner* wieder einrichten.

**Am einfachsten mit dem Skript** (prüft alles und erklärt jeden Fehler, verändert sonst nichts).
Im Warden+-Projektordner in PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\set-device-owner.ps1
```

Nur prüfen, ohne etwas zu setzen: `... set-device-owner.ps1 -CheckOnly`.
Findet es adb nicht: `... set-device-owner.ps1 -AdbPath C:\platform-tools\adb.exe`.
Das Skript schaltet nebenbei auch **Gray mode** frei (Erlaubnis `WRITE_SECURE_SETTINGS`, siehe
[GRAY_MODE.md](GRAY_MODE.md)).

**Oder von Hand** (im Ordner `C:\platform-tools`):

```powershell
.\adb.exe shell dpm set-device-owner com.warden.blocker/.system.WardenDeviceAdminReceiver
```

Erfolg sieht so aus: `Success: Device owner set to package com.warden.blocker`. Bleibt der Befehl
minutenlang ohne Antwort, mit Strg+C abbrechen: Auf manchen Samsung-Handys meldet Android so ein
übrig gebliebenes Konto. Schritt 4 noch einmal durchgehen, Handy neu starten.

## Schritt 6: Konten wieder anmelden

**Einstellungen → Konten und Sicherung → Konten verwalten → Konto hinzufügen.** Das stört den Device
Owner nicht mehr.

1. **Samsung-Konto** zuerst, dann in *Samsung Find* prüfen, ob das Handy wieder gefunden werden darf.
2. **Google-Konto**, dann die übrigen Konten und Messenger.
3. **Nachsehen:** Kontakte, Kalender, Samsung Pass (Fingerabdruck neu registrieren), Wallet-Karten,
   Galaxy Watch, Banking-Apps. Manche Banking- oder Firmen-Apps mögen verwaltete Geräte nicht.
4. USB-Debugging ausschalten und Samsungs „Automatische Blockierung“ wieder an. Sie verhindert auch
   App-Installationen außerhalb der Stores: Für ein Warden+-Update musst du sie kurz ausschalten.

## Schritt 7: Regeln in Warden+ einschalten

Warden+ öffnen → **Settings → Protection → Maximum protection**. Jede Regel hat einen eigenen Schalter.

**Sicher anfangen:** Lass *Block protection* in den ersten Tagen auf **Off**, dann wirkt der Notausgang
sofort. Schalte die Regeln einzeln ein und prüfe danach Telefon, Banking und Messenger. Erst wenn alles
passt, stellst du PIN, „Delay“ oder „Locked until“ ein.

| Regel | Was sie tut |
|---|---|
| Switch off blocked apps | Während die Sperre läuft, legt Android hart gesperrte Apps (und Apps, deren Limit erreicht ist) still – sie sind ausgegraut und gehen auch ohne Bedienungshilfe nicht auf. Telefon, Einstellungen, Startbildschirm, Tastatur und Warden+ werden nie stillgelegt. Apps mit „Pause“ bleiben benutzbar. |
| Always-on website filter | Android hält den Warden+-Filter (VPN) dauerhaft verbunden; „Trennen“ geht nicht. |
| Lock VPN settings | VPN-Einstellungen gesperrt – kein anderes VPN kann den Filter ersetzen. |
| Block uninstalling Warden+ | Warden+ lässt sich nicht deinstallieren (auch nicht per PC). |
| Lock app controls | „Beenden erzwingen“, „Daten löschen“, „Deinstallieren“ sind für alle Apps gesperrt. |
| Lock date & time | Uhrzeit kommt automatisch aus dem Netz und lässt sich nicht verstellen – Zeitpläne können nicht ausgetrickst werden. |
| Block safe mode | Der abgesicherte Modus (startet ohne Warden+) ist gesperrt. |
| Switch off VPN apps | Während die Sperre läuft, legt Android erkannte VPN-Apps still (außer denen, die du als „Trusted VPN“ erlaubt hast) – kein anderes VPN kann den Website-Filter verdrängen. |
| Lock Private DNS | „Privates DNS“ steht auf Automatisch und lässt sich nicht auf einen Anbieter (z. B. dns.google) stellen – verschlüsseltes DNS am Filter vorbei geht nicht. |

Bewusst **nicht** dabei: Werksreset sperren und USB-Debugging sperren – sonst gäbe es keinen
Rückweg mehr außerhalb der App.

## Wieder entfernen (Notausgang)

**So geht es sauber:**

1. *Settings → Protection → Maximum protection*, ganz unten **Remove device owner** → **Remove**.
2. Je nach *Block protection*: ohne Schutz sofort, mit PIN nach der PIN, bei „Delay“ oder „Locked
   until“ nach deren Wartezeit – aber **nie länger als 24 Stunden**. Nach einer Wartezeit tippst du
   am selben Ort auf **Remove device owner now**.
3. Es erscheint *Device owner removed. All rules are lifted.* Apps, VPN, Uhrzeit, Privates DNS,
   abgesicherter Modus und neue Profile sind wieder frei.
4. **Nachsehen** (am PC, optional): `adb shell dpm list-owners` antwortet `no owners`.
5. Warden+ ist jetzt eine normale App. Willst du es behalten: Blockieren kurz prüfen und bei Bedarf
   neu einschalten, ebenso *Uninstall protection*. Sonst kannst du es normal deinstallieren.

Android verlangt dafür keine Abmeldung der Konten (auf einem echten Handy noch nicht getestet).
Sicherer Ordner und Dual Messenger lassen sich danach wieder einrichten. Für einen neuen Device Owner
sind wieder alle Schritte nötig.

**Wenn etwas klemmt:**

- **PIN vergessen?** Auf dem gesperrten Einstellungs-Bildschirm steht ebenfalls *Remove device owner*.
  Ohne PIN dauert es immer 24 Stunden, dann geht es.
- **Warden+ startet nicht mehr?** Dieselbe oder eine neuere Version darüber installieren:
  `adb install -r warden-plus.apk`. Das geht auch mit allen Regeln an, die Einstellungen bleiben.
  Danach oben bei Punkt 1 weitermachen.
- **Per PC geht das Entfernen nicht:** `dpm remove-active-admin` und `adb uninstall` lehnt Android
  ab. Der Weg führt immer über die App.
- **Allerletzter Ausweg** ist ein Werksreset. Warden+ sperrt ihn absichtlich nicht. Er löscht alles
  auf dem Handy; vorher Google- und Samsung-Konto abmelden, sonst fragt das Handy danach.

**Vor Verkauf oder Weitergabe:** erst *Remove device owner*, dann Konten abmelden, dann zurücksetzen.

## Typische Fehlermeldungen

| Meldung (gekürzt) | Bedeutung | Lösung |
|---|---|---|
| `no devices/emulators found` | Handy nicht erkannt | Datenkabel nutzen, USB-Debugging an, „Zulassen“ tippen |
| `unauthorized` | PC noch nicht freigegeben | Handy entsperren, „USB-Debugging zulassen?“ → Zulassen |
| `...already some accounts on the device` | Noch ein Konto angemeldet | Alle Konten abmelden (Schritt 4), evtl. neu starten |
| `...already several users on the device` | Sicherer Ordner / Dual Messenger / Arbeitsprofil | Entfernen (Schritt 4), neu starten |
| `...device owner is already set` | Schon ein Device Owner da | Ist es Warden+: fertig. Sonst Firmenhandy → IT fragen |
| `...the device is already provisioned` | Gerät gilt als „fertig eingerichtet“ (selten, Hersteller-abhängig) | Konten/Profile prüfen; manche Geräte erlauben es nur direkt nach einem Werksreset |
| `Unknown admin: ComponentInfo{...}` | Warden+ fehlt oder ist zu alt | Aktuelle Warden+-Version installieren und einmal öffnen |
| `SecurityException` / `MANAGE_DEVICE_ADMINS` | Das Handy verbietet USB-Befehle | Samsung: „Automatische Blockierung“ aus (Schritt 1). Andere Hersteller: in den Entwickleroptionen „USB-Debugging (Sicherheitseinstellungen)“ einschalten |

## Hinweise für Samsung (Knox)

- Samsung-Geräte unterstützen den Device Owner normal (Android-Enterprise-Standard). Knox selbst
  musst du nicht einrichten.
- Nach der Einrichtung zeigt das Handy evtl. „Dieses Gerät wird von deiner Organisation verwaltet“ –
  die „Organisation“ ist Warden+ auf deinem eigenen Handy. Warden+ liest keine Daten und kann das
  Handy weder sperren noch löschen.
- Ist dein Handy über **Knox Mobile Enrollment / Knox Guard** an eine Firma gebunden (Firmen- oder
  Leasinghandy), geht die Einrichtung nicht – und sollte es auch nicht.
- Das Samsung-Konto heißt in Android `com.osp.app.signin`; das Skript zeigt es als „Samsung-Konto“.
- One UI 6+: **Automatische Blockierung** (Auto Blocker) muss für die Einrichtung aus sein (Schritt 1).

## Updates

App-Updates von Warden+ funktionieren als Device Owner ganz normal. Ausnahme: der Wechsel von einer
**Debug-** auf eine **Release-Version** (anderer Schlüssel) braucht eine Deinstallation – dafür vorher
den Device Owner in der App entfernen.

## Quellen

- Konten entfernen (Samsung): <https://www.samsung.com/us/support/answer/ANS10002868/>
- Sicherer Ordner (Samsung): <https://www.samsung.com/us/support/answer/ANS10001401>
- Samsung Pass (Samsung): <https://www.samsung.com/us/support/answer/ANS10002776>
- Find My Mobile (Samsung): <https://www.samsung.com/au/support/apps-services/how-do-i-deactivate-find-my-mobile>
- Hängender Befehl auf Samsung (CCSWE App Manager): <https://ccswe.com/app-manager/device-owner/>

---

## English summary

Device-owner mode lets Android itself enforce Warden+'s rules (no root): suspend blocked apps,
always-on VPN, lock VPN settings, block uninstalling Warden+, block Force stop / Clear data, lock
date & time, block safe mode – each switch on its own in *Settings → Protection → Maximum protection*.
Setup, rules, update and removal are tested on an Android 14 emulator without accounts (0.5.1), not yet
on a real Samsung phone with accounts.

1. Enable **Developer options → USB debugging** (Samsung One UI 6+: turn **Auto Blocker** off).
2. Get Google's **SDK Platform-Tools**: <https://developer.android.com/tools/releases/platform-tools>
3. **Back up first:** test your passwords and second factor on another device, sync, move files out of
   Secure Folder, back up chats, expect to re-add Wallet cards and fingerprints in Samsung Pass.
4. Remove Secure Folder and Dual Messenger, then **sign out of every account**, Samsung last (this also
   turns Find My Mobile off). With a work profile, stop. **Secure Folder and Dual Messenger can't be
   set up again while Warden+ is device owner** – Android forbids new profiles.
5. Run `powershell -ExecutionPolicy Bypass -File scripts\set-device-owner.ps1` (checks everything,
   explains errors), or `adb shell dpm set-device-owner com.warden.blocker/.system.WardenDeviceAdminReceiver`.
6. Sign back in to your accounts, Samsung first; check Samsung Find, Pass and Wallet.
7. Pick the rules in Warden+ one by one. Keep Block protection **Off** at first, so the exit is instant.

**Way back:** *Settings → Protection → Maximum protection → Remove device owner* lifts every rule and
ends device-owner mode — after at most 24 hours of waiting, even with a forgotten PIN (from the locked
Settings screen). Check with `adb shell dpm list-owners` (`no owners`). It can't be removed via ADB; if
Warden+ doesn't start, install the same or a newer version over it (`adb install -r`). A factory reset
is only the last resort and is never locked.
