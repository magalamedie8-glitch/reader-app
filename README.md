# Reader

    reader-web\       screens (HTML/CSS/JS). Runs alone in a browser: cd reader-web; npx serve
    reader-android\   Android shell + floating bubble. Packages ..\reader-web
    .github\workflows\android.yml   builds the APK on GitHub (no local Java or SDK needed)

## Get the APK without installing anything heavy
1. Push this folder to GitHub (branch main).
2. Open the repo > Actions > "Build Android APK". It starts by itself on every push (about 5-10 minutes).
3. Open the finished run, download "reader-debug-apk", unzip it, send app-debug.apk to your phone and install it.
