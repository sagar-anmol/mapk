package com.combinedsdk.kimotv

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.TextView
import java.net.URLEncoder

class TrailerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trailer)
        findViewById<ImageButton>(R.id.btn_trailer_back).setOnClickListener { finishWithFade() }
        val title = intent.getStringExtra("title") ?: getString(R.string.trailer)
        findViewById<TextView>(R.id.trailer_title).text = title
        val query = intent.getStringExtra("query") ?: "$title official trailer"
        val web = findViewById<WebView>(R.id.trailer_web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }
        web.webViewClient = object : WebViewClient() {}
        web.loadUrl("https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8"))
    }
}
