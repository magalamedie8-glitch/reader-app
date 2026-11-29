# Reader (web)

Photograph a page (or paste text) and hear it read aloud, with the current sentence highlighted.
Plain HTML, CSS and JS. No build step.

## Run it
```powershell
cd reader-web
npx serve
```
Open the address it prints in Edge. (Opening index.html by double-click will not work: ES modules need a server.)
On your phone, use the same Wi-Fi and open http://<laptop-ip>:3000. The camera needs HTTPS, so for phone camera tests deploy to GitHub Pages.

## Files
- index.html  screens and layout
- style.css   Teal/Paper theme from Theme.kt
- app.js      screens, settings, history (Data.kt + MainActivity.kt)
- ocr.js      Tesseract.js text recognition (Ocr.kt)
- speaker.js  sentence-by-sentence reading (Speaker.kt)
