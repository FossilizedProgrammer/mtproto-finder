package com.mtprotofinder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * Donate screen, mirroring niloofar_vpn's DonateScreen: a quiet
 * thank-you page with the diamond image, the QR code on white, the
 * raw Monero address and a copy button. This app has no Compose, so
 * the same layout is built with plain views.
 */
class DonateActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguage.apply(this)
        super.onCreate(savedInstanceState)
        setContentView(buildContent())
    }

    private fun buildContent(): View {
        val root = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(BACK_TOP, BACK_MID, BACK_BOTTOM)
            )
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(20), d(28), d(20), d(28))
        }
        root.addView(column)
        column.addView(buildHeader(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        column.addView(View(this), LinearLayout.LayoutParams(1, d(4)))

        val diamond = ImageView(this).apply {
            setImageResource(R.drawable.donate_diamond)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(d(116), d(99))
            contentDescription = null
        }
        column.addView(diamond)

        column.addView(TextView(this).apply {
            text = getString(R.string.donate_title)
            textSize = 24f
            setTextColor(GOLD)
                            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(14) }
        })

        column.addView(heartBadge(), LinearLayout.LayoutParams(
            d(30), d(30)
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = d(14)
        })

        column.addView(TextView(this).apply {
            text = getString(R.string.donate_thanks2)
            textSize = 14f
            setTextColor(MUTED)
            gravity = Gravity.CENTER
            setPadding(d(8), 0, d(8), 0)
            setLineSpacing(0f, 1.25f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(14) }
        })

        column.addView(qrCard(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = d(18)
        })

        column.addView(addressCard(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = d(14) })

        column.addView(TextView(this).apply {
            text = getString(R.string.donate_hint2)
            textSize = 11f
            setTextColor(MUTED)
            alpha = 0.75f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = d(14) }
        })

        return root
    }

    private fun buildHeader(): View {
        val back = TextView(this).apply {
            text = "‹"
            textSize = 28f
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.donate_back)
            isClickable = true
            setOnClickListener { finish() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back, LinearLayout.LayoutParams(d(44), d(44)))
            addView(TextView(this@DonateActivity).apply {
                text = getString(R.string.donate_title)
                textSize = 18f
                setTextColor(TEXT)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                setPadding(d(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
        }
    }

    /** Small gold circle with a heart, as in niloofar_vpn HeartBadge. */
    private fun heartBadge(): View {
        val heart = ImageView(this).apply {
            setImageResource(R.drawable.ic_heart)
            contentDescription = null
        }
        val badge = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = oval(withAlpha(GOLD, 31)) // gold at 12% alpha
            addView(heart, LinearLayout.LayoutParams(d(16), d(16)))
        }
        return badge
    }

    /** The QR code sits on white: scanners need the quiet zone. */
    private fun qrCard(): View {
        val qr = ImageView(this).apply {
            setImageResource(R.drawable.donate_monero_qr)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.donate_qr)
            layoutParams = LinearLayout.LayoutParams(d(212), d(212))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(d(12), d(12), d(12), d(12))
            background = rounded(Color.WHITE, 20)
            elevation = d(8).toFloat()
            addView(qr)
        }
        return card
    }

    private fun addressCard(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(16), d(16), d(16), d(16))
        }
        column.addView(TextView(this).apply {
            text = getString(R.string.donate_address_label)
            textSize = 11f
            setTextColor(GOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
        })
        // Selectable, so the user can long-press and copy the address by hand.
        val address = TextView(this).apply {
            text = DonateInfo.MONERO_ADDRESS
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            setPadding(d(4), d(10), d(4), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        column.addView(address)
        column.addView(MaterialButton(this).apply {
            text = getString(R.string.donate_copy2)
            setOnClickListener { copyAddress() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = d(14)
            }
        })
        return column.apply {
            background = rounded(withAlpha(SURFACE_VARIANT, 179), 18, withAlpha(GOLD, 97))
        }
    }

    private fun copyAddress() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Monero address", DonateInfo.MONERO_ADDRESS))
        Toast.makeText(this, R.string.donate_copied2, Toast.LENGTH_SHORT).show()
    }

    // --- Style helpers ---

    private fun rounded(fill: Int, radiusDp: Int, strokeColor: Int? = null) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = d(radiusDp).toFloat()
            if (strokeColor != null) {
                setStroke(d(1).coerceAtLeast(1), strokeColor)
            }
        }

    private fun oval(fill: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun d(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        // Lotus night palette from niloofar_vpn Theme.kt.
        val BACK_TOP = 0xFF0A1220.toInt()
        val BACK_MID = 0xFF06080E.toInt()
        val BACK_BOTTOM = 0xFF0C0A18.toInt()
        const val TEXT = 0xFFEDF1F7.toInt()
        const val MUTED = 0xFF9AA6B9.toInt()
        val SURFACE_VARIANT = 0xFF171D28.toInt()
        val GOLD = 0xFFFFCB8B.toInt() // tertiary
    }
}
