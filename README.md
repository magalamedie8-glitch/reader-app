# Reader

    reader-web\       screens (HTML/CSS/JS). Runs alone in a browser: cd reader-web; npx serve
    reader-android\   Android shell + floating bubble. Packages ..\reader-web
    .github\workflows\android.yml   builds the APK on GitHub (no local Java or SDK needed)

## Get the APK without installing anything heavy
1. Push this folder to GitHub (branch main).
2. Open the repo > Actions > "Build Android APK". It starts by itself on every push (about 5-10 minutes).
3. Open the finished run, download "reader-debug-apk", unzip it, send app-debug.apk to your phone and install it.

## The Reader button (Android app)
- Turn it on in Reader (Home or Settings). Best mode: allow Reader in Android's Accessibility settings.
  Reader then reads the real text of the page you are on (no screen recording, no overlay permission).
  Pictures of text fall back to a screenshot + on-device OCR (Android 11+).
- Tap the button = read the page. Tap again = pause. Press and hold = drag over the part you want.
- Screen-capture mode (no Accessibility) is still available for older phones.
- Privacy: Reader looks at the screen only when the button is tapped, never listens to events, skips password
  fields, and never stores or sends what it reads.
- Google Play reviews accessibility apps strictly (a declaration and a clear explanation are required).
  A sideloaded APK has no such review.
