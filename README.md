# Reader

    reader-web\       screens (HTML/CSS/JS). Runs alone in a browser: cd reader-web; npx serve
    reader-android\   Android shell + floating bubble. Packages ..\reader-web
    .github\workflows\android.yml   builds the APK on GitHub (no local Java or SDK needed)

## Get the APK without installing anything heavy
1. Push this folder to GitHub (branch main).
2. Open the repo > Actions > "Build Android APK". It starts by itself on every push (about 5-10 minutes).
3. Easiest: on the phone open https://github.com/magalamedie8-glitch/reader-app/releases/latest/download/app-debug.apk and install it.
   (Or open the finished run, download "reader-debug-apk" under Artifacts, unzip it and install app-debug.apk.)

## The Reader button (Android app)
- Tapping the Reader icon on the phone simply shows the round Reader button (first time: a plain setup screen).
  No need to open the app to switch it on. It is on every page, also after a restart.
- Press the round button: a column of big labelled buttons opens down the right edge:
  **Read / Pause**, **Pick** (drag over the part to read), **Save**, **Speed** (slider), **Voice** (pitch slider + choose a voice),
  **Reader** (open the app: Saved texts, settings), **Hide**.
- Titles and paragraphs get a real pause, so a heading no longer runs into the text under it.
- Nothing is stored unless Save is pressed. Saved texts are listed in the app under Saved (cloud backup is off).
- Reads the page's real text; pictures of text fall back to a screenshot + on-device OCR (Android 11+).
- Android 13+ greys out Accessibility for apps installed from a file until "Allow restricted settings" is chosen in the app's
  info page (the setup screen explains this). Apps from Google Play do not have this step.
- Privacy page: reader-web/privacy.html (needs your contact email before it is used in a store listing).
