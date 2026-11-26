# Reader (Android shell)

Shows the web screens from ..\reader-web in a WebView and adds the floating bubble (screen capture + OCR + speech).

Easiest build: push the whole folder to GitHub; the workflow in .github\workflows builds the APK for you
(see the README one level up). To build on your own machine instead you need JDK 17, the Android SDK and about
2 GB of free RAM:  .\gradlew.bat assembleDebug

Using the bubble: open Reader > Floating bubble > Turn on. Android asks for "Display over other apps", then for
screen capture. Go to any app and tap the bubble to read that screen; tap again to stop; drag to move it.
