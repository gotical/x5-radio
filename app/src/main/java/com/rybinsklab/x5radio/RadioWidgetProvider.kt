package com.rybinsklab.x5radio

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Виджет на рабочий стол: текущая частота и кнопки ±.
 *
 * Виджет показывает последнюю известную частоту (хранится в prefs
 * самим приложением) и отправляет команду в приложение через PendingIntent.
 */
class RadioWidgetProvider : AppWidgetProvider() {

    companion object {
        const val PREFS = "ryblab_widget"
        const val K_FREQ = "freq_khz"
        const val K_MODE = "mode"
        const val K_BAND = "band"

        fun update(ctx: Context, freqKhz: Int, mode: String, band: String) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(K_FREQ, freqKhz)
                .putString(K_MODE, mode)
                .putString(K_BAND, band)
                .apply()
            val ids = AppWidgetManager.getInstance(ctx)
                .getAppWidgetIds(ComponentName(ctx, RadioWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                ctx.sendBroadcast(
                    Intent(ctx, RadioWidgetProvider::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                )
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context, id))
        }
    }

    private fun buildViews(context: Context, id: Int): RemoteViews {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val freq = p.getInt(K_FREQ, 0)
        val mode = p.getString(K_MODE, "") ?: ""
        val band = p.getString(K_BAND, "") ?: ""

        val views = RemoteViews(context.packageName, R.layout.widget_radio)

        views.setTextViewText(
            R.id.widget_freq,
            if (freq > 0) "%d.%03d".format(freq / 1000, freq % 1000) else "--.---"
        )
        views.setTextViewText(
            R.id.widget_meta,
            listOf(band, mode).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "нет данных" }
        )

        views.setOnClickPendingIntent(R.id.widget_down, actionIntent(context, id, MainActivity.TILE_TUNE_DOWN))
        views.setOnClickPendingIntent(R.id.widget_up, actionIntent(context, id, MainActivity.TILE_TUNE_UP))
        views.setOnClickPendingIntent(R.id.widget_open, openIntent(context, id))
        return views
    }

    private fun actionIntent(context: Context, id: Int, action: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_TILE_ACTION, action)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        }
        return PendingIntent.getActivity(
            context, id + action.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openIntent(context: Context, id: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context, id + 7777, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
