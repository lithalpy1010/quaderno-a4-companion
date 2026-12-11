package com.quaderno.companion

import android.app.Application
import android.webkit.WebView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class QuadernoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { WebView.enableSlowWholeDocumentDraw() }
        PDFBoxResourceLoader.init(applicationContext)
    }
}
