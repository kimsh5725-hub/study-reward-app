package com.kimsh5725.studyreward.guard

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.ImageDecoder
import android.os.Build
import android.provider.Settings
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.ParentPin
import com.kimsh5725.studyreward.update.AppUpdater

/**
 * C05 lock screen (soft lock). Shown when the child's time is used up and
 * re-shown by [LockGuardService] whenever a non-allowed app actually comes
 * to the foreground. Allowed basics (phone / messages) stay reachable;
 * everything else goes through solving problems or asking a parent.
 *
 * Design (2026-12-23): only "문제 풀어 시간 얻기" is a big pill button.
 * Allowed apps are round app icons with a label underneath, four per row,
 * so adding more allowed apps only adds a row instead of another
 * full-width button. "부모님께 시간 요청하기" stays a quiet text button
 * at the bottom (it opens the parent PIN gate).
 *
 * Preview mode (EXTRA_PREVIEW) is for the parent/test flow: it does not
 * engage the watchdog lock state and the back button still works.
 */
class LockActivity : Activity() {

    private var preview = false

    /**
     * Lying-down mascot loop (95a1a0b) on API 28+; falls back to the
     * static mascot when animations are turned off (움직임 줄이기)
     * or decoding fails.
     */
    private fun setLockMascot(image: ImageView) {
        val animationsOff = Settings.Global.getFloat(
            contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ) == 0f
        if (Build.VERSION.SDK_INT < 28 || animationsOff) {
            image.setImageResource(R.drawable.mascot_default)
            return
        }
        runCatching {
            val source = ImageDecoder.createSource(
                resources, R.drawable.mascot_lock_lying_anim,
            )
            val drawable = ImageDecoder.decodeDrawable(source)
            image.setImageDrawable(drawable)
            (drawable as? AnimatedImageDrawable)?.start()
        }.onFailure {
            image.setImageResource(R.drawable.mascot_default)
        }
    }

    /** One allowed app on the lock screen. [fallback] shows when no icon resolves. */
    private data class AllowedApp(
        val label: String,
        val fallback: String,
        val intent: Intent,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!preview && !GuardState.isLocked(this)) {
            GuardState.setLocked(this, true)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }

        layout.addView(text(
            "풀고놀이 v${AppUpdater.currentVersionName(this)}", 12f, muted = true,
        ))
        // Mascot on a soft round halo.
        layout.addView(FrameLayout(this).apply {
            background = oval(CORAL_SOFT)
            layoutParams = LinearLayout.LayoutParams(dp(156), dp(156))
            addView(ImageView(this@LockActivity).apply {
                setLockMascot(this)
                layoutParams = FrameLayout.LayoutParams(dp(124), dp(124), Gravity.CENTER)
            })
        })
        layout.addView(text("시간을 다 썼어요", 30f, bold = true).apply {
            setPadding(0, dp(20), 0, dp(4))
        })
        layout.addView(text("문제를 풀면 시간을 더 얻을 수 있어요.", 16f, muted = true))
        if (preview) {
            layout.addView(TextView(this).apply {
                text = "미리보기 · 실제 잠금은 걸리지 않아요"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(CORAL_DARK))
                background = rounded(CORAL_SOFT, 999)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            })
        }

        layout.addView(primaryButton("문제 풀어 시간 얻기") {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        })

        val allowed = listOf(
            AllowedApp("전화", "📞", Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))),
            AllowedApp(
                "문자", "💬",
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
        )
        layout.addView(text("허용된 앱", 13f, muted = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(28); bottomMargin = dp(4) }
        })
        layout.addView(allowedAppGrid(allowed))

        layout.addView(Button(this).apply {
            text = "부모님께 시간 요청하기"
            textSize = 15f
            isAllCaps = false
            setTextColor(Color.parseColor(MUTED))
            background = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48),
            ).apply { topMargin = dp(20) }
            setOnClickListener { parentUnlock() }
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(BG))
            isFillViewport = true
            addView(layout)
        })
    }

    /** Round-icon grid: [COLUMNS] per row, extra apps wrap to the next row. */
    private fun allowedAppGrid(apps: List<AllowedApp>): LinearLayout {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        apps.chunked(COLUMNS).forEach { rowApps ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            rowApps.forEach { row.addView(allowedAppCell(it)) }
            // Keep a short last row aligned to the same columns.
            repeat(COLUMNS - rowApps.size) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            grid.addView(row)
        }
        return grid
    }

    private fun allowedAppCell(app: AllowedApp): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            contentDescription = app.label
            setPadding(0, dp(10), 0, dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                runCatching { startActivity(app.intent) }
                    .onFailure {
                        Toast.makeText(this@LockActivity, "${app.label} 앱을 열 수 없어요.", Toast.LENGTH_SHORT).show()
                    }
            }
        }
        val icon = resolveIcon(app.intent)
        if (icon != null) {
            cell.addView(ImageView(this).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = oval(SURFACE)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            })
        } else {
            cell.addView(TextView(this).apply {
                text = app.fallback
                textSize = 26f
                gravity = Gravity.CENTER
                background = oval(SURFACE, BORDER)
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            })
        }
        cell.addView(TextView(this).apply {
            text = app.label
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(INK))
            setPadding(dp(2), dp(6), dp(2), 0)
        })
        return cell
    }

    /** The real app icon for an intent (dialer / messenger), or null. */
    private fun resolveIcon(intent: Intent): Drawable? = runCatching {
        packageManager.resolveActivity(intent, 0)?.activityInfo?.loadIcon(packageManager)
    }.getOrNull()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Locked: back does not leave C05. Preview keeps normal back.
        if (preview) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun parentUnlock() {
        val prefs = getSharedPreferences(PARENT_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_PIN_HASH, null)
        if (saved == null) {
            Toast.makeText(this, "먼저 부모 모드에서 PIN을 설정해 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val input = EditText(this).apply {
            hint = "PIN 6자리"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(6))
            gravity = Gravity.CENTER
            textSize = 24f
        }
        AlertDialog.Builder(this)
            .setTitle("부모님께 시간 요청하기")
            .setMessage("부모님이 6자리 PIN을 입력하면 잠금이 풀려요.")
            .setView(input)
            .setPositiveButton("확인") { _, _ ->
                val pin = input.text.toString().trim()
                val salt = prefs.getString(KEY_PIN_SALT, "") ?: ""
                if (ParentPin.isValidFormat(pin) && ParentPin.hash(pin, salt) == saved) {
                    if (!preview) GuardState.setLocked(this, false)
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    )
                    finish()
                } else {
                    Toast.makeText(this, "PIN이 맞지 않아요.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun oval(fill: String, stroke: String? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fill))
            if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
        }

    private fun rounded(fill: String, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fill))
        }

    private fun text(value: String, sizeSp: Float, bold: Boolean = false, muted: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = sizeSp
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(if (muted) MUTED else INK))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(6))
        }
    private fun primaryButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 19f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = rounded(CORAL, 999)
        elevation = dp(4).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64),
        ).apply { topMargin = dp(28) }
        setOnClickListener { onClick() }
    }

    companion object {
        const val EXTRA_PREVIEW = "preview"
        private const val COLUMNS = 4
        // Design tokens (docs/SCREEN_PLAN.md §1.1).
        private const val BG = "#FFF6EB"
        private const val SURFACE = "#FFFFFF"
        private const val INK = "#1F2937"
        private const val MUTED = "#6B7280"
        private const val BORDER = "#F3E2D3"
        private const val CORAL = "#FF7A59"
        private const val CORAL_DARK = "#E85D3D"
        private const val CORAL_SOFT = "#FFF0E8"
        // Same store MainActivity's parent gate uses.
        private const val PARENT_PREFS = "parent_settings"
        private const val KEY_PIN_HASH = "parent_pin_hash"
        private const val KEY_PIN_SALT = "parent_pin_salt"
    }
}
