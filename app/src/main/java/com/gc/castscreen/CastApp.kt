package com.gc.castscreen

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlin.random.Random

class CastApp : Application() {

    lateinit var prefs: SharedPreferences
        private set

    /** 设备 UDN,首次生成后持久化,保证手机端不会每次都当成新设备 */
    lateinit var deviceUuid: String
        private set

    /** 手机端搜索时看到的设备名 */
    lateinit var deviceName: String
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences("castscreen", Context.MODE_PRIVATE)

        deviceUuid = prefs.getString(KEY_UUID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_UUID, it).apply()
        }
        deviceName = prefs.getString(KEY_NAME, null) ?: defaultName().also {
            prefs.edit().putString(KEY_NAME, it).apply()
        }
    }

    private fun defaultName(): String =
        "客厅的电视-%02d".format(Random.nextInt(100))

    companion object {
        private const val KEY_UUID = "device_uuid"
        private const val KEY_NAME = "device_name"

        lateinit var instance: CastApp
            private set
    }
}
