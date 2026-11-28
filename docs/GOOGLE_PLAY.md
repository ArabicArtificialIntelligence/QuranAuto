# Publishing Quran Auto on Google Play

A step-by-step checklist for publishing this app from your Google Play developer account, with **apptrek.online** as the developer website.

Play Console screens and policies change over time. If a menu name below doesn't match, search for it in the Play Console's search bar.

---

## 0. Before you start (decisions that can't be changed later)

| Item | Value in this project | Notes |
|---|---|---|
| Package name | `online.apptrek.quranauto` | Permanent once uploaded (`applicationId` in `app/build.gradle.kts`). The Kotlin source packages stay `com.arabai.quranauto`, which Play doesn't see. |
| App name | Quran Auto | You can change it later. Store title max 30 characters. |
| Target API | 36 | Already set. Google Play requires new apps and updates to target a recent API level. |
| Version | `versionCode = 1`, `versionName = "1.0.0"` | Increase `versionCode` by 1 for **every** upload. |

### Audio rights (do this first)

The recitations are streamed from mp3quran.net's CDN. Google Play can remove an app for using content without permission.
- Read mp3quran.net's terms of use.
- Ideally, email them for written permission to use their audio and the `ayat_timing` API in a published app. Keep their reply.
- Put the attribution in the store description (already shown in the app).

---

## 1. Create the upload key (once)

Keep this file and its passwords safe: back it up outside the computer. If it's lost, you'll have to ask Google support to reset the upload key.

```powershell
mkdir keys
```

```powershell
& "F:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore keys\quranauto-upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
```

Then create `keystore.properties` in the project root, next to `settings.gradle.kts`. It's in `.gitignore` and is never pushed to GitHub:

```properties
storeFile=keys/quranauto-upload.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=upload
keyPassword=YOUR_KEY_PASSWORD
```

## 2. Build the release bundle (.aab)

```powershell
$env:JAVA_HOME="F:\Program Files\Android\Android Studio\jbr"; .\gradlew.bat testDebugUnitTest bundleRelease
```

The output is `app\build\outputs\bundle\release\app-release.aab`. Google Play accepts only `.aab` for new apps, not `.apk`.

When Play Console asks about **Play App Signing**, accept it. Google keeps the app signing key, and your `.jks` becomes the *upload* key.

## 3. Host the pages on apptrek.online

Play needs a public **privacy policy URL**. A ready page, in Arabic and English, is in [`docs/privacy-policy.html`](privacy-policy.html). It says the app collects no personal data.

1. Upload it to your site, for example `https://apptrek.online/quranauto/privacy.html`. Make sure it opens without a login.
2. Optionally add an app page, for example `https://apptrek.online/quranauto/`, with a description, screenshots and a support email. Use it as the **Website** in the store listing.
3. Use a support email you check, for example on the apptrek.online domain.

## 4. Create the app in Play Console

Play Console → **Create app**:
- App name: `Quran Auto`
- Default language: Arabic (ar) – add English as a second listing language if you like
- App or game: **App**. Free or paid: **Free**. Note that a free app can never be changed to paid.
- Accept the declarations.

## 5. "Set up your app" tasks (Dashboard)

Complete each item:

1. **Privacy policy:** your apptrek.online URL.
2. **App access:** "All functionality is available without special access" (there's no login).
3. **Ads:** "No, my app does not contain ads".
4. **Content rating:** fill in the questionnaire. Category: *Reference, News, or Educational*, and answer "No" to violence, sexual content and the rest. The expected rating is "Everyone" / 3+.
5. **Target audience:** choose **18 and over**, or 13+. Picking under-13 ages puts the app under the Families policy, which adds extra requirements.
6. **News app:** No.
7. **Data safety:** see below.
8. **Government app:** No.
9. **Financial features:** None.
10. **Health:** None.
11. **Foreground service permissions:** see below. This is required because the app declares foreground services.

### Data safety answers

- Does your app collect or share any of the required user data types? **No.**
- The app sends no personal data. It only downloads audio and verse timings from mp3quran.net, and it stores settings and downloads on the device.
- Is all data encrypted in transit? Audio is fetched over HTTPS, so **Yes** if Play asks.
- Users can delete data by uninstalling the app or using "Delete all" on the downloads screen.

### Foreground service declaration

The app uses two foreground service types. Play Console → **App content → Foreground service permissions**:

| Type | Why | What to show in the demo video |
|---|---|---|
| `mediaPlayback` | Plays Quran audio in the background, in the car and with the screen off | Start a selection, lock the phone, and the audio keeps playing with a notification |
| `dataSync` | Downloads surah audio for offline listening, at the user's request | Open "التنزيل للاستماع دون إنترنت", tap download, and the progress notification appears |

Record a short screen video (e.g. with the phone's screen recorder), upload it to YouTube as **Unlisted**, and paste the link.

## 6. Store listing

**Grow → Store presence → Main store listing:**

| Field | Suggested |
|---|---|
| App name (≤30) | Quran Auto |
| Short description (≤80) | استمع لآيات أو صفحات أو أجزاء محددة من القرآن في سيارتك عبر Android Auto |
| Full description (≤4000) | Explain: choose verses from–to, page or page range, juz; Android Auto by touch; 10 reciters; repeat each verse ×2–×5; repeat the selection with a beep; offline downloads; resume. Credit: «التلاوات وتوقيت الآيات: mp3quran.net · بيانات المصحف: Tanzil.net» |
| App icon | 512×512 PNG, 32-bit, ≤1 MB |
| Feature graphic | 1024×500 PNG/JPG |
| Phone screenshots | 2–8, e.g. the player, reciter list and downloads screen |
| Car screenshots | None. Android Auto has no screenshot field; put car photos among the phone screenshots (`store/screenshot-5.png` to `-7.png`) |


Ready-made graphics (icon, feature graphic and 7 screenshots) are in [`store/`](../store/README.md).

**Category and contact details** are on a separate page: **Grow users → Store presence → Store settings**.
- App or game: **App**. Category: **Books & Reference** (or Education).
- Contact: your support email, and the website (e.g. https://apptrek.online/quranauto/) once it exists.

## 7. Enable Android Auto

**Test and release → Advanced settings → Form factors → Add form factor → Android Auto.** Wording may differ slightly.

If **Android Auto** isn't in the *Add form factor* menu yet (you only see Android TV, Wear OS, Android Automotive OS…), upload the signed `.aab` to a testing track first (step 8). Google's requirement for Android Auto is "release an Android Auto app bundle to a testing track", and Play reads the car declaration from the bundle. Then check the menu again.

> ⚠️ The list also has **Android Automotive OS**. Don't pick it. That one is for cars with Google built in and asks for its own build, release track and portrait/landscape car screenshots. If you added it by mistake (the Store listing then shows an "Android Automotive OS screenshots" section), remove it from the same Form factors page. Quran Auto only needs **Android Auto**.
- Accept the Android for Cars terms.
- The app already declares `com.google.android.gms.car.application` (`automotive_app_desc.xml`) and a `MediaLibraryService`, which is what Android Auto media apps need.
- Google reviews car apps against the **Car App Quality guidelines**. For example, it checks that nothing requires typing while driving and that text isn't too long. This review can take longer than a normal one.

> Android Automotive OS (cars with built-in Google) is a separate form factor and needs a separate build. It isn't covered here.

## 8. Testing tracks

### If your developer account is a *personal* account created after November 2023

Google requires a **closed test with at least 12 testers who stay opted in for 14 days in a row** before you can apply for production.

1. **Test and release → Testing → Closed testing → Create track.**
2. Upload `app-release.aab` and write release notes (Arabic/English).
3. Add testers by email list or Google Group, and share the opt-in link with them. They install from Play.
4. After 14 days with 12+ testers, go to **Dashboard → Apply for production access** and answer the questions about your test.

### If it's an *organization* account

You can go straight to **Production**, though an internal test first is still a good idea.

**Internal testing** (up to 100 testers, available within minutes) is the quickest way to check the Play-signed build on your own phone and in your car.

## 9. Release to production

**Test and release → Production → Create new release** → upload the `.aab` (or promote the tested release) → choose countries, e.g. all countries → **Review release → Start rollout**.

The first review usually takes from a few days to about a week, and longer with Android Auto.

## 10. Updates

1. Increase `versionCode` (2, 3, …) and `versionName` in `app/build.gradle.kts`.
2. Build with `.\gradlew.bat bundleRelease`.
3. Play Console → Production (or a testing track) → Create new release → upload → roll out.

---

## Common rejection reasons for this kind of app

- **Missing or broken privacy policy URL.** Make sure the apptrek.online page is reachable.
- **Foreground service declaration missing or video not clear.**
- **Intellectual property.** Audio used without permission; see step 0.
- **Android Auto quality.** Overly long list titles, or features that only work on the phone. The app already keeps everything tap-only in the car.
- **Metadata.** Don't use other apps' or brands' names in the title or description, and don't repeat keywords.
