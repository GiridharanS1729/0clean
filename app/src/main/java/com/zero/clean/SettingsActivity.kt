package com.zero.clean

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        SystemInsets.apply(this)

        val versionView = findViewById<TextView>(R.id.settingsVersion)
        val updatesContainer = findViewById<LinearLayout>(R.id.settingsUpdatesContainer)
        val portfolioButton = findViewById<Button>(R.id.settingsPortfolioButton)
        val githubButton = findViewById<Button>(R.id.settingsGithubButton)
        val privacyButton = findViewById<Button>(R.id.settingsPrivacyButton)
        val sponsorButton = findViewById<Button>(R.id.settingsSponsorButton)

        versionView.text = "Version ${installedVersionName()}"
        renderUpdates(updatesContainer)

        portfolioButton.setOnClickListener { openLink(PORTFOLIO_URL) }
        githubButton.setOnClickListener { openLink(GITHUB_URL) }
        privacyButton.setOnClickListener {
            startActivity(Intent(this, PrivacyActivity::class.java))
        }
        sponsorButton.setOnClickListener { openLink(SPONSOR_URL) }
    }

    private fun installedVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName
                ?.takeIf { it.isNotBlank() }
                ?: VersionUpdates.LATEST_VERSION
        } catch (_: Throwable) {
            VersionUpdates.LATEST_VERSION
        }
    }

    private fun renderUpdates(container: LinearLayout) {
        container.removeAllViews()
        val verticalPadding = dp(5)
        VersionUpdates.entries.forEachIndexed { index, update ->
            val row = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) topMargin = dp(8)
                }
                setPadding(0, verticalPadding, 0, verticalPadding)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(color(R.color.text_secondary))
                setLineSpacing(0f, 1.1f)
                text = buildUpdateLine(update)
            }
            container.addView(row)
        }
    }

    private fun buildUpdateLine(update: VersionUpdate): SpannableStringBuilder {
        val title = SpannableStringBuilder()
            .append(update.version)
            .append("  ")
            .append(update.title)
        title.setSpan(
            ForegroundColorSpan(color(R.color.teal)),
            0,
            update.version.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        title.setSpan(
            StyleSpan(Typeface.BOLD),
            0,
            title.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        title.setSpan(
            ForegroundColorSpan(color(R.color.text_primary)),
            update.version.length,
            title.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        if (update.isLatest) {
            val tagStart = title.length
            title.append("  LATEST")
            title.setSpan(
                ForegroundColorSpan(color(R.color.teal)),
                tagStart,
                title.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            title.setSpan(
                RelativeSizeSpan(0.72f),
                tagStart,
                title.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return title.append('\n').append(update.summary)
    }

    private fun openLink(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            fallbackCopy(url)
        } catch (_: SecurityException) {
            fallbackCopy(url)
        } catch (_: Throwable) {
            fallbackCopy(url)
        }
    }

    private fun fallbackCopy(url: String) {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("0clean link", url))
            toast("No browser found. Link copied: $url")
        } catch (_: Throwable) {
            toast("Unable to open link: $url")
        }
    }

    private fun color(resId: Int): Int = resources.getColor(resId, theme)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val PORTFOLIO_URL = "https://giridharans.vercel.app"
        const val GITHUB_URL = "https://github.com/GiridharanS1729/0clean"
        const val SPONSOR_URL = "https://buymeacoffee.com/giridharans1729"
    }
}