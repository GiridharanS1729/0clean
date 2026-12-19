package com.zero.clean

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy)
        SystemInsets.apply(this)
        findViewById<Button>(R.id.privacyBackButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.privacyText).text = PRIVACY_TEXT
    }

    companion object {
        private val PRIVACY_TEXT = """
            0clean is an offline app. It does not collect, transmit, sell, or share your data.

            NO DATA COLLECTION
            0clean does not request Android's INTERNET permission, so it cannot send your app list, usage history, storage statistics, reports, or device information to a server.

            There is no account, sign-in, advertising, analytics, tracking, telemetry, crash reporting, cloud sync, or remote database.

            WHAT STAYS ON YOUR DEVICE
            0clean reads information Android already provides: installed user apps, foreground usage and last-used times, app/data/cache sizes, and device RAM and storage totals. This information is used only to render the app's screens and reports.

            USAGE ACCESS
            Usage Access is a special Android permission you grant in system settings. 0clean uses it for app usage and storage analytics. You can revoke it at any time.

            ACCESSIBILITY - OPTIONAL
            Accessibility is needed only when you use Stop or Cache. It opens the system App Info page and taps Android's own Force stop or Clear cache control after your request. It checks the expected app and control, never taps Clear storage or Clear data, and stops if the screen is not recognized.

            0clean turns its Accessibility service off when you quit or swipe away the app, not when you switch apps. You can also turn it off in Android settings at any time.

            REPORTS
            PDF and PNG reports are generated locally. Sharing is always your choice through Android's share sheet. Reports are saved to Downloads only when you export them.

            PERMISSIONS
            QUERY_ALL_PACKAGES lets 0clean list installed user apps. REORDER_TASKS lets it return to its own screen after Stop/Cache. Neither permission gives access to messages, passwords, notifications, or personal content.

            THIRD-PARTY LINKS
            Settings includes links to GitHub, Buy Me a Coffee, and the developer's portfolio. Tapping one opens your browser. No usage, storage, or report data is sent to those sites.
        """.trimIndent()
    }
}