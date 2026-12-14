package com.combinedsdk.kimotv

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView

class TextPageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_text_page)
        findViewById<ImageButton>(R.id.btn_text_back).setOnClickListener { finishWithFade() }
        findViewById<TextView>(R.id.text_title).text = intent.getStringExtra("title") ?: ""
        findViewById<TextView>(R.id.text_body).text = intent.getStringExtra("body") ?: ""
    }
}
