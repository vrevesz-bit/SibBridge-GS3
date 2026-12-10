# SibBridge GS3 — Sibionics GS3 → xDrip+ híd

Könnyűsúlyú Android háttérszolgáltatás, amely a **Sibionics GS3** CGM szenzor élő vércukoradatait a Sibionics Follow (Companion) rendszerén keresztül lekérdezi, majd egy helyi Nightscout-kompatibilis szerveren (`http://127.0.0.1:17585`) keresztül továbbítja az **xDrip+** alkalmazásba.

---

## Újdonságok a v1.1.2 kiadásban

* **Öngyógyító kapcsolat:** Átmeneti Sibionics szerverhiba, karbantartás vagy token-lejárat esetén az alkalmazás nem áll le, hanem 60 másodpercenként automatikusan újracsatlakozik.
* **Automatikus indulás újraindítás után (`BOOT_COMPLETED`):** Telefon-újraindítás vagy alkalmazásfrissítés után automatikusan elindul a háttérben.
* **Megújult sötét kártyás felület és élő napló:** Nagy, kontrasztos vércukor- és trendkijelző, pontos szenzor- és lekérdezési időbélyeg, valamint beépített 20 soros szerver eseménynapló.
* **Aláírt Release APK:** Optimalizált, hivatalosan aláírt telepítőcsomag a GitHub Releases alatt.

---

## Előfeltételek (Sibionics fiók és megosztás)

1. **Fő Sibionics GS3 alkalmazás:** Ebben fut az aktív szenzorod.
2. **Sibionics Follow (SiCompanion) fiók:**
   * Regisztrálj egy külön **Sibionics Follow (SiCompanion)** fiókot (egy másik e-mail címmel, mint a fő szenzoros fiókod).
   * A fő **Sibionics GS3** alkalmazásban küldj Cukoradatok megosztása - Sibionics Companion meghívót erre a Follow e-mail címre, majd fogadd el a Follow fiókban.
   * ⚠️ **Fontos:** Miután bejelentkeztél a **SibBridge GS3** alkalmazásba a Follow fiókkal, a hivatalos *Si Companion* alkalmazást ne nyisd meg újra ugyanazon a telefonon, mert az új belépés érvényteleníti a SibBridge munkamenetét!

---

## 1. APK letöltése és telepítése (Android / Samsung)

1. **APK letöltése:** Nyisd meg a jobb oldali **Releases** menüpontot, és töltsd le a legfrissebb `SibBridge-GS3.apk` fájlt.
2. **Samsung Automatikus blokkoló kikapcsolása (One UI 6+ készülékeken):**
   * **Beállítások** → **Biztonság és adatvédelem** → **Automatikus blokkoló (Auto Blocker)** → kapcsold **KI** (telepítés után vissza is kapcsolható).
3. **Ismeretlen forrás engedélyezése:**
   * **Beállítások** → **Alkalmazások** → válaszd ki a böngészőt vagy fájlkezelőt (pl. **Chrome**, **Brave** vagy **Saját fájlok**) → **Ismeretlen alkalmazások telepítése** → **Engedélyezés ebből a forrásból: BE**.
4. **Telepítés:** Nyisd meg a **Saját fájlok → Letöltések** mappában a `SibBridge-GS3.apk` fájlt, és telepítsd (Google Play Protect figyelmeztetésnél: **További részletek ( lenyíló menü ) → Telepítés mindenképp**).

---

## 2. A SibBridge GS3 és az xDrip+ beállítása

1. Nyisd meg a **SibBridge GS3** alkalmazást, add meg a **Sibionics Follow (Companion)** fiókod e-mail címét és jelszavát, majd koppints a **MENTÉS ÉS SZINKRONIZÁLÁS INDÍTÁSA** gombra.
2. Az **xDrip+** alkalmazásban:
   * **☰ Menü → Beállítások → Inter-app beállítások:** az **xDrip Web Service ( xDrip webszolgáltatás ) ** legyen **KI** kapcsolva.
   * **☰ Menü → Beállítások → Adatforrás beállítása (Hardware Data Source):** válaszd a **Nightscout Follower** opciót.
   * **Nightscout URL:** `http://127.0.0.1:17585`
   * **Poll interval:** 5 perc.
3. **Akkumulátor- és háttérvédelem (kötelező):**
   * **Beállítások → Alkalmazások → SibBridge GS3 → Akkumulátor → Nem korlátozott** (ugyanezt az **xDrip+** appnál is).
   * A legutóbbi alkalmazások (feladatkezelő) nézetben koppints a **SibBridge GS3** ikonjára, és válaszd az **Alkalmazás zárolása (Keep open)** opciót.

---

## Jogi nyilatkozat

Független, nyílt forráskódú segédprogram, nem áll kapcsolatban a Sibionics gyártójával. Nem minősül orvostechnikai eszköznek; terápiás döntéseket mindig hivatalos vércukormérővel történő ellenőrzés alapján hozz!
