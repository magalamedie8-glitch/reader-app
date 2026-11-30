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
- First time the app opens it shows a plain setup screen (with a "Read these steps to me" button). Switching Reader on in
  Android's Accessibility settings is the only permission needed. After that the round button is on every page, also after
  a restart. No overlay permission and no screen-recording prompt.
- Press the round button to open its menu: **Read** (or Pause), **Pick** (drag over the part to read), **Save**, **Speed**, **Hide**.
  Every icon has a word under it.
- Nothing is stored unless Save is pressed. Saved texts are listed in the app under Saved (cloud backup is off).
- Reads the page's real text; pictures of text fall back to a screenshot + on-device OCR (Android 11+).
- Android 13+ greys out Accessibility for apps installed from a file until "Allow restricted settings" is chosen in the app's
  info page (the setup screen explains this). Apps from Google Play do not have this step.
- Screen-capture mode (no Accessibility) is still available from the setup screen.
- Privacy: Reader looks at the screen only when the button is used, never listens to events, skips password fields, and
  never sends what it reads anywhere.
- Google Play reviews accessibility apps strictly (a declaration and a clear explanation are required).
