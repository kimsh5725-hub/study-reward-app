package com.kimsh5725.studyreward

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Entry screen skeleton. Parent/child mode split lives in one package;
 * real navigation and Firebase wiring come in the next step.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
        }
        layout.addView(TextView(this).apply {
            text = "풀고놀이"
            textSize = 32f
            gravity = Gravity.CENTER
        })
        layout.addView(TextView(this).apply {
            text = "부모 모드 / 아이 모드 골격"
            textSize = 16f
            gravity = Gravity.CENTER
        })
        setContentView(layout)
    }
}
