# Reader (web)

Photograph a page, share a link or text, or paste something, and hear it read aloud.
Plain HTML, CSS and JS. No build step.

## Run it
    cd reader-web
    npx serve
Open the address it prints in Edge (http://localhost:3000).

## Ways in
- Take a photo / Upload an image / Capture screen (desktop) -> pick the area to read -> Read
- Paste text or a link (a link becomes the clean article text)
- Share from another app (Android, after installing the web app: browser menu > Install app)
- Android app: Share, or "Read with Reader" in the text selection menu

## Files
- index.html, style.css      screens and look
- app.js                     screens, settings, sharing
- ocr.js                     Tesseract.js text recognition with word boxes
- select.js                  picking words with a dragged rectangle
- article.js                 link -> clean article text (Mozilla Readability)
- speaker.js                 sentence-by-sentence reading; in the Android app it hands over to the background player
- speech.js                  sentence endings and spoken clean-up
- lazy.js                    loads helper scripts only when needed
- manifest.webmanifest, sw.js, icons/   installable web app + share target
