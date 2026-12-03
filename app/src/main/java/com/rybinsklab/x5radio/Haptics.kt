package com.rybinsklab.x5radio

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Виброотклик на действия пульта: шаг тюнинга, слоты, старт скана.
 * Учитывает настройку AppSettings.haptics; там, где контекста нет
 * (чистые колбеки VM), можно звать с Application-контекстом.
 */
object Haptics {

    @Volatile
    var enabled: Boolean = true

    fun tick(ctx: Context) {
        if (!enabled) return
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    ?: return
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            }
            // короткий сухой тик — 12 мс, без жужжания
            v.vibrate(VibrationEffect.createOneShot(12L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
            // вибрация — не критична: на MIUI без permission VIBRATE и т.п.
            // просто молча пропускаем (крашило приложение на тапе по ленте)
        }
    }
}
