package com.kimsh5725.studyreward.guard

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.ParentPin

/**
 * C05 lock screen (soft lock). Shown when the child's time is used up and
 * re-shown by [LockGuardService] whenever a non-allowed app actually comes
 * to the foreground. Allowed basics (phone / messages) stay reachable;
 * everything else goes through solving problems or the parent PIN.
 *
 * Preview mode (EXTRA_PREVIEW) is for the parent/test flow: it does not
 * engage the watchdog lock state and the back button still works.
 */
class LockActivity : Activity() {

    private var preview = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!preview && !GuardState.isLocked(this)) {
            GuardState.setLocked(this, true)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
            setBackgroundColor(Color.parseColor("#FFF8F0"))
        }
        layout.addView(ImageView(this).apply {
            setImageResource(R.drawable.mascot_default)
            layoutParams = LinearLayout.LayoutParams(dp(140), dp(140))
        })
        layout.addView(text("시간을 다 썼어요", 30f, bold = true))
        layout.addView(
            text("문제를 풀면 시간을 더 얻을 수 있어요.", 17f, muted = true),
        )
        if (preview) {
            layout.addView(text("미리보기 · 실제 잠금은 걸리지 않아요", 14f, muted = true))
        }
        layout.addView(button("▶  문제 풀어 시간 얻기") {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        })
        layout.addView(button("📞 전화") {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
        })
        layout.addView(button("💬 문자") {
            startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        })
        layout.addView(button("부모님 확인") { parentUnlock() })
        setContentView(layout)
    }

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
            gravity = Gravity.CENTER
            textSize = 24f
        }
        AlertDialog.Builder(this)
            .setTitle("부모님 확인이 필요해요")
            .setMessage("6자리 PIN을 입력하면 잠금이 풀려요.")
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

    private fun text(value: String, sizeSp: Float, bold: Boolean = false, muted: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = sizeSp
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(if (muted) "#6B7280" else "#1F2937"))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 18f
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(56),
        ).apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    }

    companion object {
        const val EXTRA_PREVIEW = "preview"
        // Same store MainActivity's parent gate uses.
        private const val PARENT_PREFS = "parent_settings"
        private const val KEY_PIN_HASH = "parent_pin_hash"
        private const val KEY_PIN_SALT = "parent_pin_salt"
    }
}
