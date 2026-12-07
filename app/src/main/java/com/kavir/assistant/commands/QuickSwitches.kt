package com.kavir.assistant.commands

import android.provider.Settings
import com.kavir.assistant.Prefs
import com.kavir.assistant.Text

/** A button in the swipe-down quick settings panel. [labels] are the names the panel may show. */
data class QuickSwitch(
    val key: String,
    val title: String,
    val spoken: List<String>,
    val labels: List<String>,
    val settings: String
)

object QuickSwitches {
    val builtIn: List<QuickSwitch> = listOf(
        QuickSwitch("wifi", "Wi-Fi", listOf("wifi", "wi fi", "وای فای", "وایفای"), listOf("Wi-Fi", "Wi‑Fi", "WiFi", "وای‌فای", "Internet"), Settings.ACTION_WIFI_SETTINGS),
        QuickSwitch("bluetooth", "Bluetooth", listOf("bluetooth", "بلوتوث"), listOf("Bluetooth", "بلوتوث"), Settings.ACTION_BLUETOOTH_SETTINGS),
        QuickSwitch(
            "data", "Mobile data",
            listOf("mobile data", "cellular data", "data", "internet", "اینترنت", "داده", "دیتا"),
            listOf("Mobile data", "Cellular data", "Data", "داده تلفن همراه", "داده‌های تلفن همراه", "داده همراه"),
            Settings.ACTION_DATA_ROAMING_SETTINGS
        ),
        QuickSwitch("airplane", "Airplane mode", listOf("airplane mode", "flight mode", "airplane", "حالت هواپیما", "هواپیما"), listOf("Airplane mode", "Flight mode", "Airplane", "حالت هواپیما"), Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        QuickSwitch("location", "Location", listOf("location", "gps", "لوکیشن", "موقعیت مکانی"), listOf("Location", "موقعیت مکانی", "مکان‌یاب"), Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        QuickSwitch("hotspot", "Hotspot", listOf("hotspot", "hot spot", "هات اسپات", "نقطه اتصال"), listOf("Mobile Hotspot", "Hotspot", "نقطه اتصال"), Settings.ACTION_WIRELESS_SETTINGS),
        QuickSwitch("rotate", "Auto rotate", listOf("auto rotate", "rotation", "چرخش خودکار"), listOf("Auto rotate", "Portrait", "Landscape", "چرخش خودکار"), Settings.ACTION_DISPLAY_SETTINGS),
        QuickSwitch("nfc", "NFC", listOf("nfc"), listOf("NFC"), Settings.ACTION_NFC_SETTINGS),
        QuickSwitch("saver", "Battery saver", listOf("battery saver", "power saving", "power saver"), listOf("Battery saver", "Power saving", "Power saver", "صرفه‌جویی در باتری"), Settings.ACTION_BATTERY_SAVER_SETTINGS)
    )

    fun custom(name: String) =
        QuickSwitch("custom:$name", name, listOf(Text.normalize(name)), listOf(name), Settings.ACTION_SETTINGS)

    fun all(prefs: Prefs): List<QuickSwitch> = builtIn + prefs.customSwitches().map { custom(it) }
}
