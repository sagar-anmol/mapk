package com.combinedsdk.kimotv

import android.app.Application
import com.combinedsdk.CombinedSdk
import com.combinedsdk.SdkConfig

class KimoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        KimoSdk.init(
            CombinedSdk.create(
                this,
                SdkConfig(
                    secret = BuildConfig.COMBINED_SECRET,
                    kid = "k1",
                    baseUrl = "https://cdnbunny.247kimo.eu.org",
                )
            )
        )
    }
}

object KimoSdk {
    lateinit var sdk: CombinedSdk
        private set

    fun init(sdk: CombinedSdk) {
        this.sdk = sdk
    }
}
