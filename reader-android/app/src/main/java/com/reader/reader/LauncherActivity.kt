package com.reader.reader

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * What opens when the Reader icon is tapped. If Reader is already allowed, it simply shows the Reader button
 * and gets out of the way, so the person can go straight to the page they want read.
 * The first time (not yet allowed) it opens the setup screen instead.
 */
class LauncherActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Access.enabled(this)) {
            Prefs(this).bubbleOn = true
            ReaderAccessibilityService.instance?.showBubble()
            Toast.makeText(this, "The Reader button is on. Open any page and press the round button.", Toast.LENGTH_LONG).show()
        } else {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }
}
