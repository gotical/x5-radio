package com.rybinsklab.x5radio

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Локальное хранилище приложения: пресеты пользователя и эфир-лог.
 *
 * SQLite из Android framework (без Room — не тянуть лишние зависимости
 * в сборку, которая идёт через Termux/proot).
 */
class RadioDb(context: Context) : SQLiteOpenHelper(context, NAME, null, VERSION) {

    companion object {
        private const val NAME = "ryblab_radio.db"
        private const val VERSION = 1

        const val T_PRESETS = "presets"
        const val T_LOG = "air_log"

        // ---- presets ----
        const val P_ID = "_id"
        const val P_FREQ = "freq_khz"
        const val P_BAND = "band"
        const val P_MODE = "mode"
        const val P_NAME = "name"
        const val P_TAGS = "tags"
        const val P_FAV = "fav"
        const val P_NOTES = "notes"
        const val P_CREATED = "created"

        // ---- log ----
        const val L_ID = "_id"
        const val L_TS = "ts"
        const val L_FREQ = "freq_khz"
        const val L_BAND = "band"
        const val L_MODE = "mode"
        const val L_RSSI = "rssi"
        const val L_SNR = "snr"
        const val L_VOLT = "volt"
        const val L_SOURCE = "source"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $T_PRESETS (
                $P_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $P_FREQ INTEGER NOT NULL,
                $P_BAND TEXT NOT NULL DEFAULT '',
                $P_MODE TEXT NOT NULL DEFAULT 'AM',
                $P_NAME TEXT NOT NULL DEFAULT '',
                $P_TAGS TEXT NOT NULL DEFAULT '',
                $P_FAV INTEGER NOT NULL DEFAULT 0,
                $P_NOTES TEXT NOT NULL DEFAULT '',
                $P_CREATED INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_presets_fav ON $T_PRESETS($P_FAV)")
        db.execSQL("CREATE INDEX idx_presets_freq ON $T_PRESETS($P_FREQ)")
        db.execSQL(
            """
            CREATE TABLE $T_LOG (
                $L_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $L_TS INTEGER NOT NULL,
                $L_FREQ INTEGER NOT NULL,
                $L_BAND TEXT NOT NULL DEFAULT '',
                $L_MODE TEXT NOT NULL DEFAULT '',
                $L_RSSI INTEGER NOT NULL DEFAULT 0,
                $L_SNR INTEGER NOT NULL DEFAULT 0,
                $L_VOLT REAL NOT NULL DEFAULT 0,
                $L_SOURCE TEXT NOT NULL DEFAULT 'ble'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_log_ts ON $T_LOG($L_TS)")
        db.execSQL("CREATE INDEX idx_log_freq ON $T_LOG($L_FREQ)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 — единственная схема на данный момент
    }

    // ---------------------------------------------------------------- пресеты

    /** Сохранить/обновить пресет. id = null → вставить новый. */
    fun savePreset(
        id: Long?,
        freqKhz: Int,
        band: String,
        mode: String,
        name: String,
        tags: String = "",
        fav: Boolean = false,
        notes: String = "",
    ): Long {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put(P_FREQ, freqKhz)
            put(P_BAND, band)
            put(P_MODE, mode)
            put(P_NAME, name)
            put(P_TAGS, tags)
            put(P_FAV, if (fav) 1 else 0)
            put(P_NOTES, notes)
            if (id == null) put(P_CREATED, System.currentTimeMillis())
        }
        return if (id == null) db.insert(T_PRESETS, null, cv)
        else {
            db.update(T_PRESETS, cv, "$P_ID = ?", arrayOf(id.toString()))
            id
        }
    }

    fun deletePreset(id: Long) {
        writableDatabase.delete(T_PRESETS, "$P_ID = ?", arrayOf(id.toString()))
    }

    fun setFav(id: Long, fav: Boolean) {
        val cv = ContentValues().apply { put(P_FAV, if (fav) 1 else 0) }
        writableDatabase.update(T_PRESETS, cv, "$P_ID = ?", arrayOf(id.toString()))
    }

    fun allPresets(): List<Preset> {
        val out = ArrayList<Preset>()
        readableDatabase.rawQuery(
            "SELECT $P_ID,$P_FREQ,$P_BAND,$P_MODE,$P_NAME,$P_TAGS,$P_FAV,$P_NOTES,$P_CREATED " +
                "FROM $T_PRESETS ORDER BY $P_FAV DESC, $P_FREQ ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Preset(
                        id = c.getLong(0),
                        freqKhz = c.getInt(1),
                        band = c.getString(2) ?: "",
                        mode = c.getString(3) ?: "AM",
                        name = c.getString(4) ?: "",
                        tags = c.getString(5) ?: "",
                        fav = c.getInt(6) == 1,
                        notes = c.getString(7) ?: "",
                        created = c.getLong(8),
                    )
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------- лог

    /** Записать точку эфир-лога. */
    fun log(
        ts: Long, freqKhz: Int, band: String, mode: String,
        rssi: Int, snr: Int, volt: Double, source: String = "ble",
    ) {
        val cv = ContentValues().apply {
            put(L_TS, ts)
            put(L_FREQ, freqKhz)
            put(L_BAND, band)
            put(L_MODE, mode)
            put(L_RSSI, rssi)
            put(L_SNR, snr)
            put(L_VOLT, volt)
            put(L_SOURCE, source)
        }
        writableDatabase.insert(T_LOG, null, cv)
    }

    /** Последние N записей лога, свежие сверху. */
    fun recentLog(limit: Int = 300): List<LogRow> {
        val out = ArrayList<LogRow>()
        readableDatabase.rawQuery(
            "SELECT $L_TS,$L_FREQ,$L_BAND,$L_MODE,$L_RSSI,$L_SNR,$L_VOLT,$L_SOURCE " +
                "FROM $T_LOG ORDER BY $L_TS DESC LIMIT ?", arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LogRow(
                        ts = c.getLong(0), freqKhz = c.getInt(1), band = c.getString(2) ?: "",
                        mode = c.getString(3) ?: "", rssi = c.getInt(4), snr = c.getInt(5),
                        volt = c.getDouble(6), source = c.getString(7) ?: "",
                    )
                )
            }
        }
        return out
    }

    /** Сводка: сколько раз слушали каждый диапазон (для статистики). */
    fun bandStats(): Map<String, Int> {
        val out = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT $L_BAND, COUNT(*) FROM $T_LOG GROUP BY $L_BAND ORDER BY COUNT(*) DESC", null
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0) ?: "?"] = c.getInt(1)
        }
        return out
    }

    /** Лучшие сигналы за всё время (топ-N по RSSI). */
    fun bestSignals(limit: Int = 50): List<LogRow> {
        val out = ArrayList<LogRow>()
        readableDatabase.rawQuery(
            "SELECT $L_TS,$L_FREQ,$L_BAND,$L_MODE,$L_RSSI,$L_SNR,$L_VOLT,$L_SOURCE " +
                "FROM $T_LOG ORDER BY $L_RSSI DESC, $L_SNR DESC LIMIT ?", arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LogRow(
                        ts = c.getLong(0), freqKhz = c.getInt(1), band = c.getString(2) ?: "",
                        mode = c.getString(3) ?: "", rssi = c.getInt(4), snr = c.getInt(5),
                        volt = c.getDouble(6), source = c.getString(7) ?: "",
                    )
                )
            }
        }
        return out
    }

    /** Очистить лог. */
    fun clearLog() {
        writableDatabase.delete(T_LOG, null, null)
    }

    /** Размер лога (сколько записей). */
    fun logCount(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $T_LOG", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0
        }
    }
}

/** Пресет пользователя (в приложении — с нормальными именами и тегами). */
data class Preset(
    val id: Long,
    val freqKhz: Int,
    val band: String,
    val mode: String,
    val name: String,
    val tags: String,
    val fav: Boolean,
    val notes: String,
    val created: Long,
) {
    /** Теги как список. */
    val tagList: List<String>
        get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

/** Запись эфир-лога. */
data class LogRow(
    val ts: Long,
    val freqKhz: Int,
    val band: String,
    val mode: String,
    val rssi: Int,
    val snr: Int,
    val volt: Double,
    val source: String,
)
