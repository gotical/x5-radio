package com.rybinsklab.x5radio

import android.content.Context
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

/**
 * Умный движок: подсказывает новичку, ЧТО и КАК слушать прямо сейчас.
 *
 * Три источника знания:
 *  1) таблица диапазонов (Bands) — какая модуляция где живёт;
 *  2) положение солнца над координатами пользователя — день/сумерки/ночь,
 *     а с ними и правила распространения КВ (низкие лучше ночью,
 *     высокие днём, «серая линия» на закате/рассвете);
 *  3) солнечные индексы hamqsl (SFI/Kp/условия по диапазонам) — насколько
 *     ионосфера щедрая и не штормит ли.
 *
 * На выходе — тройка рекомендаций «диапазон + модуляция + почему»,
 * по которой работают smart-карточки и автопоиск.
 */
object SmartEngine {

    // ---------- модель ----------

    data class Solar(
        val sfi: Int,        // солнечный поток 10.7 см
        val aIndex: Int,
        val kIndex: Int,
        val sunspots: Int,
        /** Условия hamqsl: "80m-40m" -> "day" to "Good". */
        val conditions: Map<String, Pair<String, String>>, // name -> (time, quality)
        val updated: Long = 0,
    ) {
        val stormy: Boolean get() = kIndex >= 4
        val active: Boolean get() = sfi >= 130
    }

    data class Rec(
        val bandName: String,
        val minHz: Long,
        val maxHz: Long,
        val mode: String,
        val score: Int,       // 0..100
        val reason: String,   // человеческое объяснение
    )

    enum class Daylight { DAY, TWILIGHT, NIGHT }

    // ---------- солнце ----------

    /**
     * Приблизительная высота солнца (NOAA, точность ~1°) в градусах:
     * > 0 день, −6..0 сумерки, < −6 ночь.
     */
    fun sunElevation(lat: Double, lon: Double, utcMillis: Long = System.currentTimeMillis()): Double {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMillis }
        val doy = cal.get(Calendar.DAY_OF_YEAR)
        val hour = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0
        val g = 2.0 * PI / 365.0 * (doy - 1 + (hour - 12) / 24.0)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) -
                0.014615 * cos(2 * g) - 0.040849 * sin(2 * g)) // минуты
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) -
                0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
                0.002697 * cos(3 * g) + 0.00148 * sin(3 * g) // рад
        val tstMin = hour * 60 + eqTime + 4 * lon
        val ha = Math.toRadians(tstMin / 4.0 - 180.0)
        val latR = Math.toRadians(lat)
        val cosZen = sin(latR) * sin(decl) + cos(latR) * cos(decl) * cos(ha)
        return Math.toDegrees(asin(cosZen.coerceIn(-1.0, 1.0)))
    }

    fun daylight(lat: Double, lon: Double, utcMillis: Long = System.currentTimeMillis()): Daylight {
        val e = sunElevation(lat, lon, utcMillis)
        return when {
            e > 0.0 -> Daylight.DAY
            e > -6.0 -> Daylight.TWILIGHT
            else -> Daylight.NIGHT
        }
    }

    // ---------- веса диапазонов (день / сумерки / ночь) ----------

    private data class Weight(val day: Double, val twilight: Double, val night: Double)

    private fun weightFor(b: Bands.Band): Weight = when (b.name) {
        "MW1", "MW2", "MW3" -> Weight(0.15, 0.50, 1.00)
        "160M" -> Weight(0.10, 0.60, 0.95)
        "80M", "75M", "90M" -> Weight(0.20, 0.70, 0.95)
        "60M" -> Weight(0.30, 0.80, 0.90)
        "49M" -> Weight(0.35, 0.85, 0.85)
        "41M" -> Weight(0.45, 0.90, 0.80)
        "31M" -> Weight(0.60, 0.90, 0.70)
        "25M" -> Weight(0.75, 0.80, 0.60)
        "22M" -> Weight(0.85, 0.60, 0.50)
        "19M" -> Weight(0.95, 0.50, 0.45)
        "16M" -> Weight(0.95, 0.45, 0.40)
        "15M" -> Weight(0.90, 0.40, 0.40)
        "13M" -> Weight(0.80, 0.30, 0.35)
        "11M" -> Weight(0.70, 0.25, 0.30)
        "CB" -> Weight(0.60, 0.30, 0.35)
        "40M" -> Weight(0.35, 0.85, 0.90)
        "30M" -> Weight(0.55, 0.85, 0.75)
        "20M" -> Weight(0.90, 0.55, 0.45)
        "17M" -> Weight(0.90, 0.45, 0.35)
        "12M" -> Weight(0.80, 0.35, 0.30)
        "10M" -> Weight(0.70, 0.30, 0.25)
        "VHF" -> Weight(0.70, 0.70, 0.70) // местное FM от солнца почти не зависит
        else -> Weight(0.50, 0.50, 0.50)
    }

    /** Модуляция, с которой стоит слушать частоту: вещание AM/FM, радио-любители LSB/USB. */
    fun recommendMode(freqHz: Long): String {
        val band = Bands.bandFor(freqHz, null) ?: return "AM"
        return band.defaultMode
    }

    // ---------- рекомендации ----------

    /**
     * Топ диапазонов под текущий момент. solar может быть null — тогда
     * движок опирается только на время суток и координаты.
     */
    fun recommendations(lat: Double, lon: Double, solar: Solar?, limit: Int = 3): List<Rec> {
        val dl = daylight(lat, lon)
        val utcHour = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            .get(Calendar.HOUR_OF_DAY)
        val out = ArrayList<Rec>()

        // сквозной множитель от солнца
        var hiBoost = 0.0   // для диапазонов выше 13 МГц
        var lowBoost = 0.0  // для диапазонов ниже 7 МГц
        var hiPenalty = 1.0
        if (solar != null) {
            if (solar.sfi >= 150) hiBoost += 0.20
            else if (solar.sfi >= 120) hiBoost += 0.10
            if (solar.kIndex >= 5) { hiPenalty = 0.45; lowBoost += 0.15 }
            else if (solar.kIndex in 4..4) { hiPenalty = 0.7; lowBoost += 0.08 }
            else if (solar.kIndex <= 2 && solar.sfi >= 120) hiBoost += 0.05
        }

        for (b in Bands.bands) {
            if (b.name == "ALL") continue
            // дубли 15M (AM и USB-версия) — обе валидны, оценку считаем одинаково
            val w0 = when (dl) {
                Daylight.DAY -> weightFor(b).day
                Daylight.TWILIGHT -> weightFor(b).twilight
                Daylight.NIGHT -> weightFor(b).night
            }
            var w = w0
            val centerMhz = (b.minHz + b.maxHz) / 2.0 / 1_000_000
            if (centerMhz > 13.0) {
                w += hiBoost
                w *= hiPenalty
            } else if (centerMhz < 7.0) {
                w += lowBoost
            }
            // сумерки добавляют дальность на средних КВ
            if (dl == Daylight.TWILIGHT && centerMhz in 9.0..22.0) w += 0.10
            w = w.coerceIn(0.0, 1.30)
            val score = (w * 100 / 1.30).toInt().coerceIn(1, 100)

            val reason = buildString {
                when (dl) {
                    Daylight.NIGHT -> append("Ночь: громче всего низкие диапазоны")
                    Daylight.DAY -> append("День: открыты верхние КВ")
                    Daylight.TWILIGHT -> append("Сумерки (серая линия): время дальнего приёма")
                }
                if (b.defaultMode != "FM") append(" · режим ${b.defaultMode}")
                if (solar != null && solar.stormy && centerMhz > 10) append(" · буря: верх деградирует")
                if (solar != null && solar.active && centerMhz > 13) append(" · SFI ${solar.sfi}: верх открыт")
            }
            out.add(Rec(b.name, b.minHz, b.maxHz, b.defaultMode, score, reason))
        }
        // уникальность по имени (15M AM и 15M USB — разные записи, обе годны)
        return out.sortedByDescending { it.score }.take(limit)
    }

    /** Короткая сводка «почему сейчас так» для карточки. */
    fun headline(lat: Double, lon: Double, solar: Solar?): String {
        val dl = daylight(lat, lon)
        val base = when (dl) {
            Daylight.NIGHT -> "Ночной эфир: работают низкие диапазоны (41M–90M, MW)"
            Daylight.TWILIGHT -> "Серая линия: дальний приём на средних КВ (19M–31M)"
            Daylight.DAY -> "День: открыты высокие КВ (11M–22M)"
        }
        if (solar == null) return base
        val storm = if (solar.stormy) " · магнитная буря (Kp ${solar.kIndex}) — ниже лучше" else ""
        val sun = if (solar.sfi > 0) " · SFI ${solar.sfi}, Kp ${solar.kIndex}" else ""
        return base + sun + storm
    }

    // ---------- hamqsl ----------

    private const val URL = "https://hamqsl.com/solarxml.php"

    /** Скачать и разобрать индексы. Бросает исключение при сбое сети. */
    fun fetchSolar(): Solar {
        val (code, body) = Net.httpGet(URL, 15000)
        if (code !in 200..299) error("hamqsl HTTP $code")
        val xml = String(body, Charsets.UTF_8)
        return parseSolar(xml)
    }

    fun parseSolar(xml: String): Solar {
        fun tag(name: String): Int =
            Regex("<$name>\\s*([0-9]+)\\s*</$name>").find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val conditions = Regex("<band name=\"([^\"]+)\" time=\"([^\"]+)\">([^<]+)</band>")
            .findAll(xml)
            .map { m -> Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3].trim()) }
            .toList()
        val map = HashMap<String, Pair<String, String>>()
        for ((name, time, quality) in conditions) map[name] = time to quality
        return Solar(
            sfi = tag("solarflux"),
            aIndex = tag("aindex"),
            kIndex = tag("kindex"),
            sunspots = tag("sunspots"),
            conditions = map,
            updated = System.currentTimeMillis()
        )
    }

    // ---------- кэш ----------

    private const val CACHE_FILE = "solar_cache.json"
    private const val CACHE_TTL = 60 * 60 * 1000L // 1 час

    fun loadCached(ctx: Context): Solar? = try {
        val f = File(ctx.filesDir, CACHE_FILE)
        if (!f.exists()) null else {
            val s = parseSolar(f.readText())
            if (System.currentTimeMillis() - s.updated > 24 * 3600 * 1000L) null else s
        }
    } catch (_: Exception) { null }

    fun saveCache(ctx: Context, s: Solar) {
        try {
            // храним сырой XML? нет — пересобираем минимальный псевдо-XML
            File(ctx.filesDir, CACHE_FILE).writeText(buildString {
                append("<solar><solardata>")
                append("<solarflux>${s.sfi}</solarflux><aindex>${s.aIndex}</aindex>")
                append("<kindex>${s.kIndex}</kindex><sunspots>${s.sunspots}</sunspots>")
                append("<updated>${s.updated}</updated>")
                append("<calculatedconditions>")
                for ((name, tv) in s.conditions) {
                    append("<band name=\"$name\" time=\"${tv.first}\">${tv.second}</band>")
                }
                append("</calculatedconditions></solardata></solar>")
            })
        } catch (_: Exception) { }
    }

    /** Кэш + обновление в фоне (вызывать из корутины). Обновляем только если час прошёл. */
    suspend fun obtain(ctx: Context, force: Boolean = false): Solar? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val cached = loadCached(ctx)
        if (cached != null && !force && System.currentTimeMillis() - cached.updated < CACHE_TTL) {
            return@withContext cached
        }
        try {
            val s = fetchSolar()
            saveCache(ctx, s)
            s
        } catch (_: Exception) {
            cached
        }
    }
}
