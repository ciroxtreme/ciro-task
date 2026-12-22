package com.ciro.alarm.data

import android.content.Context
import com.ciro.alarm.sync.BackupManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/**
 * Mode habit (aplikasi kedua di dalam CiroTask, persis mockup):
 * tipe sekali/hitung/durasi/subtask/sober, poin + hadiah + denda.
 * Semua data satu JSON di SharedPreferences "ciro_habit_db" dan ikut
 * backup Telegram lewat field "habit" di exportBackupJson (backup lama
 * tanpa field itu tetap bisa restore, data habit lokal dipertahankan).
 */
data class HabitSub(val name: String, var count: Int = 0)

data class HabitEvent(val time: Long, val label: String, var note: String = "")

data class HabitItem(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var type: String, // sekali | hitung | durasi | subtask | sober
    var target: Int = 1,
    var unit: String = "kali",
    var step: Int = 1,
    var subs: MutableList<HabitSub> = mutableListOf(),
    var progress: Int = 0,
    var periodStart: Long = 0L, // awal hari (atau awal minggu utk subtask mingguan)
    var awarded: Boolean = false, // poin target periode ini sudah diberikan
    var streak: Int = 0,
    var bestStreak: Int = 0,
    var repeat: String = "setiap hari", // setiap hari | hari kerja | tiap 2 hari | tiap minggu
    var reminderTime: String = "",
    var linkedTaskId: String = "",
    var linkedSyncedPeriod: Long = 0L,
    var skipDay: Long = 0L, // hari yang di-skip (rantai beku, tanpa denda)
    var createdAt: Long = System.currentTimeMillis(),
    // sober
    var soberStart: Long = 0L,
    var soberRecord: Int = 0,
    var relapseCount: Int = 0,
    var urgeCount: Int = 0,
    var savePerDay: Int = 0,
    var reason: String = "",
    var checkinDay: Long = 0L,
    var milestonesAwarded: MutableSet<Int> = mutableSetOf(),
    var soberDaysAwarded: Int = 0, // hari bersih yang poin 24 jamnya sudah diberikan
    // riwayat: awal hari -> 1 tercapai/check-in, 2 skip
    var history: MutableMap<Long, Int> = mutableMapOf(),
    // log kejadian: checkin, gagal, kambuh ditahan, target, skip
    var events: MutableList<HabitEvent> = mutableListOf()
) {
    fun isSober() = type == "sober"
    fun cleanMillis(now: Long = System.currentTimeMillis()): Long =
        if (soberStart > 0) (now - soberStart).coerceAtLeast(0) else 0
    fun cleanDays(now: Long = System.currentTimeMillis()): Int =
        (cleanMillis(now) / 86_400_000L).toInt()
}

data class RewardItem(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var icon: String = "🎁",
    var price: Int = 100,
    var note: String = "",
    var claimedCount: Int = 0,
    var lastClaimed: Long = 0L
)

data class PointEntry(val time: Long, val label: String, val amount: Int)

data class HabitState(
    var balance: Int = 0,
    var totalEarned: Int = 0,
    var totalSpent: Int = 0,
    var totalPenalty: Int = 0,
    var penaltyRelapseOn: Boolean = true,
    var penaltyRelapse: Int = 10,
    var penaltyMissOn: Boolean = true,
    var penaltyMiss: Int = 20,
    var ptsSekali: Int = 10, // poin per tipe habit (bisa diatur sendiri-sendiri)
    var ptsHitung: Int = 10,
    var ptsDurasi: Int = 10,
    var ptsSubtask: Int = 10,
    var ptsCheckin: Int = 15, // poin check-in bersih (bisa diatur)
    var pts24h: Int = 20, // poin tiap lewat 24 jam bersih (bisa diatur)
    var lastProcessedDay: Long = 0L,
    val habits: MutableList<HabitItem> = mutableListOf(),
    val rewards: MutableList<RewardItem> = mutableListOf(),
    val history: MutableList<PointEntry> = mutableListOf()
)

object HabitStore {
    private const val PREFS = "ciro_habit_db"
    private const val KEY = "state_json"

    // Aturan poin persis mockup Hadiah.
    fun ptsFor(state: HabitState, type: String): Int = when (type) {
        "sekali" -> state.ptsSekali; "hitung" -> state.ptsHitung
        "durasi" -> state.ptsDurasi; "subtask" -> state.ptsSubtask
        else -> state.ptsCheckin
    }
    /** Sistem beku: belum check-in hari ini -> jam berhenti di tengah malam. */
    fun lastActiveDay(h: HabitItem): Long {
        val hist = h.history.filterValues { it == 1 }.keys.maxOrNull() ?: 0L
        return maxOf(h.checkinDay, hist, startOfDay(h.soberStart))
    }
    fun isFrozen(h: HabitItem, now: Long = System.currentTimeMillis()): Boolean =
        h.isSober() && h.soberStart > 0 && h.checkinDay < startOfDay(now) &&
            startOfDay(h.soberStart) < startOfDay(now)
    fun displayMillis(h: HabitItem, now: Long = System.currentTimeMillis()): Long =
        if (isFrozen(h, now)) (startOfDay(now) - h.soberStart).coerceAtLeast(0)
        else h.cleanMillis(now)
    /** Sisa hari kesempatan check-in sebelum gagal otomatis (maks 5 hari). */
    fun freezeDaysLeft(h: HabitItem, now: Long = System.currentTimeMillis()): Int {
        val missed = ((startOfDay(now) - lastActiveDay(h)) / 86_400_000L).toInt()
        return (6 - missed).coerceAtLeast(0)
    }
    fun logEvent(h: HabitItem, label: String, note: String = "") {
        h.events.add(HabitEvent(System.currentTimeMillis(), label, note))
        if (h.events.size > 500) h.events.subList(0, h.events.size - 500).clear()
    }
    const val PTS_TASK = 5
    const val PTS_CHECKIN = 15
    const val PTS_URGE = 5
    val MILESTONES = listOf(7 to 50, 30 to 150, 60 to 300, 90 to 450)

    fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun startOfWeek(ms: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = startOfDay(ms) }
        while (c.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) c.add(Calendar.DAY_OF_YEAR, -1)
        return c.timeInMillis
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Muat state; seed contoh mockup sekali, lalu proses ganti hari. */
    fun load(ctx: Context): HabitState {
        val raw = prefs(ctx).getString(KEY, null)
        val state = if (raw == null) seed() else runCatching { fromJson(JSONObject(raw)) }
            .getOrElse { seed() }
        val taskEntries = state.history.filter {
            it.label.startsWith("task selesai:") || it.label.startsWith("task dibuka lagi:")
        }
        if (taskEntries.isNotEmpty()) {
            val sum = taskEntries.sumOf { it.amount }
            state.balance = (state.balance - sum).coerceAtLeast(0)
            state.totalEarned = (state.totalEarned -
                taskEntries.filter { it.amount > 0 }.sumOf { it.amount }).coerceAtLeast(0)
            state.history.removeAll(taskEntries)
        }
        val changed = processRollover(state) || taskEntries.isNotEmpty()
        val reset = resetPointsIfEmpty(state)
        if (raw == null || changed || reset) save(ctx, state, null)
        return state
    }

    fun save(ctx: Context, state: HabitState, backupTitle: String?) {
        prefs(ctx).edit().putString(KEY, toJson(state).toString()).apply()
        if (backupTitle != null) {
            BackupManager.triggerAutoBackup(
                ctx.applicationContext,
                TaskRepository(ctx).exportBackupJson(), backupTitle, "edit"
            )
        }
    }

    fun exportJson(ctx: Context): JSONObject = toJson(load(ctx))

    fun importJson(ctx: Context, obj: JSONObject) {
        val state = fromJson(obj)
        state.lastProcessedDay = startOfDay(System.currentTimeMillis()) - 86_400_000L
        prefs(ctx).edit().putString(KEY, toJson(state).toString()).apply()
    }

    /**
     * Hapus semua habit + semua hadiah = poin ikut reset:
     * saldo, total didapat/dibelanjakan/denda, dan riwayat poin balik 0.
     */
    fun resetPointsIfEmpty(state: HabitState): Boolean {
        if (state.habits.isNotEmpty() || state.rewards.isNotEmpty()) return false
        if (state.balance == 0 && state.totalEarned == 0 && state.totalSpent == 0 &&
            state.totalPenalty == 0 && state.history.isEmpty()) return false
        state.balance = 0; state.totalEarned = 0
        state.totalSpent = 0; state.totalPenalty = 0
        state.history.clear()
        return true
    }

    // ---------- poin ----------
    /** Tambah/kurang poin. Saldo tidak pernah minus. Return delta asli. */
    fun addPoints(state: HabitState, label: String, amount: Int, penalty: Boolean = false): Int {
        val actual = if (amount >= 0) amount else -minOf(state.balance, -amount)
        state.balance += actual
        if (actual > 0) state.totalEarned += actual
        if (penalty && actual < 0) state.totalPenalty += -actual
        if (actual != 0) {
            state.history.add(0, PointEntry(System.currentTimeMillis(), label, actual))
            while (state.history.size > 200) state.history.removeAt(state.history.lastIndex)
        }
        return actual
    }

    /** Saat habit menyelesaikan task terhubungnya, jangan dobel poin. */
    @Volatile var suppressTaskPoints: Boolean = false

    /** Task tidak dapat poin — poin cuma dari habit. */
    fun taskDoneChanged(ctx: Context, title: String, done: Boolean) {
    }

    // ---------- periode & target ----------
    fun periodStart(h: HabitItem, now: Long = System.currentTimeMillis()): Long =
        if (h.type == "subtask" && h.repeat == "tiap minggu") startOfWeek(now)
        else startOfDay(now)

    /** Samakan progress dengan periode berjalan (reset harian/mingguan). */
    fun syncPeriod(h: HabitItem, now: Long = System.currentTimeMillis()) {
        if (h.isSober()) return
        val p = periodStart(h, now)
        if (h.periodStart != p) {
            h.periodStart = p
            h.progress = 0
            h.awarded = false
            h.subs.forEach { it.count = 0 }
        }
    }

    fun reached(h: HabitItem): Boolean = !h.isSober() && h.progress >= h.target.coerceAtLeast(1)

    /**
     * Evaluasi target setelah progress berubah: tercapai = +10 & rantai
     * nambah (sekali per periode); turun lagi di bawah target = poin
     * ditarik & rantai turun. Return pesan toast atau null.
     */
    fun evaluateTarget(state: HabitState, h: HabitItem): String? {
        if (h.isSober()) return null
        val today = startOfDay(System.currentTimeMillis())
        return if (reached(h) && !h.awarded) {
            h.awarded = true
            h.streak += 1
            if (h.streak > h.bestStreak) h.bestStreak = h.streak
            h.history[today] = 1
            addPoints(state, "habit tercapai: ${h.name}", ptsFor(state, h.type))
            "[x] ${h.name} tercapai +${ptsFor(state, h.type)} poin · rantai ${h.streak}"
        } else if (!reached(h) && h.awarded) {
            h.awarded = false
            h.streak = (h.streak - 1).coerceAtLeast(0)
            if (h.history[today] == 1) h.history.remove(today)
            addPoints(state, "habit dibuka lagi: ${h.name}", -ptsFor(state, h.type))
            "[ ] ${h.name} di bawah target, poin ditarik"
        } else null
    }

    fun scheduledOn(h: HabitItem, day: Long): Boolean {
        val c = Calendar.getInstance().apply { timeInMillis = day }
        return when (h.repeat) {
            "hari kerja" -> c.get(Calendar.DAY_OF_WEEK) in Calendar.MONDAY..Calendar.FRIDAY
            "tiap 2 hari" -> {
                val diff = (day - startOfDay(h.createdAt)) / 86_400_000L
                diff >= 0 && diff % 2L == 0L
            }
            "tiap minggu" -> {
                val created = Calendar.getInstance().apply { timeInMillis = h.createdAt }
                c.get(Calendar.DAY_OF_WEEK) == created.get(Calendar.DAY_OF_WEEK)
            }
            else -> true
        }
    }

    /**
     * Ganti hari: hari yang lewat tanpa tercapai/check-in kena denda lupa
     * (kalau ON) dan rantai habit biasa putus; skip = beku tanpa denda;
     * sober hari bersihnya TIDAK reset karena lupa check-in.
     */
    private fun processRollover(state: HabitState): Boolean {
        val today = startOfDay(System.currentTimeMillis())
        if (state.lastProcessedDay == 0L) {
            state.lastProcessedDay = today - 86_400_000L
            return true
        }
        var changed = false
        var day = state.lastProcessedDay + 86_400_000L
        var guard = 0
        while (day < today && guard++ < 366) {
            for (h in state.habits) {
                if (startOfDay(h.createdAt) > day) continue
                if (!scheduledOn(h, day)) continue
                if (h.history[day] == 1 || h.history[day] == 2 || h.skipDay == day) continue
                if (state.penaltyMissOn && state.penaltyMiss > 0) {
                    addPoints(state,
                        if (h.isSober()) "denda lupa check-in bersih: ${h.name}"
                        else "denda lupa/target tidak tercapai: ${h.name}",
                        -state.penaltyMiss, penalty = true)
                }
                if (!h.isSober()) h.streak = 0
                changed = true
            }
            day += 86_400_000L
        }
        if (state.lastProcessedDay != today - 86_400_000L) {
            state.lastProcessedDay = today - 86_400_000L
            changed = true
        }
        // Gagal otomatis: lewat 5 hari belum check-in.
        for (h in state.habits.filter { it.isSober() && it.soberStart > 0 }) {
            val missed = ((today - lastActiveDay(h)) / 86_400_000L).toInt()
            if (missed > 5) {
                h.soberRecord = maxOf(h.soberRecord, h.cleanDays())
                h.relapseCount += 1
                logEvent(h, "gagal otomatis (5 hari belum checkin)")
                if (state.penaltyRelapseOn && state.penaltyRelapse > 0)
                    addPoints(state, "denda gagal otomatis: ${h.name}",
                        -state.penaltyRelapse, penalty = true)
                h.soberStart = System.currentTimeMillis()
                h.soberDaysAwarded = 0
                h.checkinDay = 0L
                h.milestonesAwarded.clear()
                h.streak = 0
                changed = true
            }
        }
        // Milestone sober yang baru tercapai.
        for (h in state.habits.filter { it.isSober() }) {
            val days = h.cleanDays()
            if (days > h.soberRecord) { h.soberRecord = days; changed = true }
            if (days > h.soberDaysAwarded) {
                val diff = days - h.soberDaysAwarded
                if (state.pts24h > 0) addPoints(state,
                    "lewat 24 jam bersih: ${h.name}" + if (diff > 1) " ($diff hari)" else "",
                    diff * state.pts24h)
                h.soberDaysAwarded = days
                changed = true
            }
            for ((m, pts) in MILESTONES) {
                if (days >= m && m !in h.milestonesAwarded) {
                    h.milestonesAwarded.add(m)
                    addPoints(state, "milestone sober $m hari: ${h.name}", pts)
                    changed = true
                }
            }
        }
        return changed
    }

    // ---------- seed contoh mockup ----------
    private fun seed(): HabitState {
        val now = System.currentTimeMillis()
        val today = startOfDay(now)
        fun hist(daysAgoDone: List<Int>): MutableMap<Long, Int> =
            daysAgoDone.associate { (today - it * 86_400_000L) to 1 }.toMutableMap()
        val sober = HabitItem(
            name = "Sober — tanpa rokok", type = "sober", unit = "hari",
            streak = 47, bestStreak = 63, reminderTime = "21.00",
            soberStart = now - 47L * 86_400_000L - 6L * 3_600_000L, soberDaysAwarded = 47,
            soberRecord = 63, relapseCount = 2, urgeCount = 9,
            savePerDay = 10_000, reason = "napas enteng, dompet aman",
            milestonesAwarded = mutableSetOf(7, 30),
            history = hist(listOf(1, 2, 3, 4, 5))
        )
        val state = HabitState(
            balance = 385, totalEarned = 735, totalSpent = 350,
            lastProcessedDay = today - 86_400_000L
        )
        state.habits.addAll(listOf(
            sober,
            HabitItem(name = "Wall angel", type = "durasi", target = 10, unit = "mnt",
                step = 1, progress = 10, periodStart = today, awarded = true,
                streak = 287, bestStreak = 287, reminderTime = "07.00",
                history = hist(listOf(0, 1, 2, 3, 4, 5, 6))),
            HabitItem(name = "Latihan lari", type = "sekali", target = 1, unit = "kali",
                streak = 9, bestStreak = 14, reminderTime = "06.00",
                history = hist(listOf(1, 2, 3, 4, 5, 6))),
            HabitItem(name = "Minum air putih", type = "hitung", target = 8, unit = "cangkir",
                step = 1, progress = 6, periodStart = today, streak = 5, bestStreak = 12,
                history = hist(listOf(1, 2, 3, 4, 5))),
            HabitItem(name = "Olahraga", type = "subtask", target = 3, unit = "kali",
                repeat = "tiap minggu", progress = 2, periodStart = startOfWeek(now),
                streak = 4, bestStreak = 6,
                subs = mutableListOf(HabitSub("Lari", 1), HabitSub("Yoga", 1), HabitSub("Tenis", 0)),
                history = hist(listOf(2, 4))),
            HabitItem(name = "Membaca", type = "durasi", target = 30, unit = "mnt",
                step = 5, progress = 35, periodStart = today, awarded = true,
                streak = 6, bestStreak = 9, history = hist(listOf(0, 1, 2, 3, 4, 5)))
        ))
        state.rewards.addAll(listOf(
            RewardItem(name = "Kopi susu / jajan kecil", icon = "☕", price = 100,
                note = "jajan bebas, sudah dibayar poin", claimedCount = 2,
                lastClaimed = now - 24L * 86_400_000L),
            RewardItem(name = "Game 1 jam", icon = "🎮", price = 150,
                note = "main tanpa rasa bersalah", claimedCount = 1,
                lastClaimed = now - 10L * 86_400_000L),
            RewardItem(name = "Makan enak", icon = "🍜", price = 300, note = "menu favorit"),
            RewardItem(name = "Bioskop", icon = "🎬", price = 450, note = "film pilihan sendiri"),
            RewardItem(name = "Gear lari", icon = "👟", price = 1200, note = "sepatu/aksesoris lari"),
            RewardItem(name = "Jalan-jalan", icon = "🧳", price = 2500, note = "trip kecil")
        ))
        state.history.addAll(listOf(
            PointEntry(now - 3_600_000L, "habit tercapai: Wall angel", 10),
            PointEntry(now - 86_400_000L, "check-in bersih: Sober — tanpa rokok", 15),
            PointEntry(now - 2 * 86_400_000L, "beli hadiah: Kopi susu / jajan kecil", -100),
            PointEntry(now - 3 * 86_400_000L, "milestone sober 30 hari: Sober — tanpa rokok", 150)
        ))
        return state
    }

    // ---------- JSON ----------
    fun toJson(s: HabitState): JSONObject = JSONObject().apply {
        put("balance", s.balance); put("totalEarned", s.totalEarned)
        put("totalSpent", s.totalSpent); put("totalPenalty", s.totalPenalty)
        put("penaltyRelapseOn", s.penaltyRelapseOn); put("penaltyRelapse", s.penaltyRelapse)
        put("penaltyMissOn", s.penaltyMissOn); put("penaltyMiss", s.penaltyMiss)
        put("ptsSekali", s.ptsSekali); put("ptsHitung", s.ptsHitung)
        put("ptsDurasi", s.ptsDurasi); put("ptsSubtask", s.ptsSubtask); put("ptsCheckin", s.ptsCheckin); put("pts24h", s.pts24h)
        put("lastProcessedDay", s.lastProcessedDay)
        put("habits", JSONArray().apply {
            s.habits.forEach { h ->
                put(JSONObject().apply {
                    put("id", h.id); put("name", h.name); put("type", h.type)
                    put("target", h.target); put("unit", h.unit); put("step", h.step)
                    put("subs", JSONArray().apply {
                        h.subs.forEach { put(JSONObject().apply {
                            put("name", it.name); put("count", it.count)
                        }) }
                    })
                    put("progress", h.progress); put("periodStart", h.periodStart)
                    put("awarded", h.awarded); put("streak", h.streak)
                    put("bestStreak", h.bestStreak); put("repeat", h.repeat)
                    put("reminderTime", h.reminderTime); put("linkedTaskId", h.linkedTaskId)
                    put("linkedSyncedPeriod", h.linkedSyncedPeriod)
                    put("skipDay", h.skipDay); put("createdAt", h.createdAt)
                    put("soberStart", h.soberStart); put("soberRecord", h.soberRecord)
                    put("relapseCount", h.relapseCount); put("urgeCount", h.urgeCount)
                    put("savePerDay", h.savePerDay); put("reason", h.reason)
                    put("checkinDay", h.checkinDay); put("soberDaysAwarded", h.soberDaysAwarded)
                    put("milestonesAwarded", JSONArray(h.milestonesAwarded.toList()))
                    put("history", JSONObject().apply {
                        h.history.forEach { (k, v) -> put(k.toString(), v) }
                    })
                    put("events", JSONArray().apply {
                        h.events.forEach { e -> put(JSONObject().apply {
                            put("time", e.time); put("label", e.label); put("note", e.note)
                        }) }
                    })
                })
            }
        })
        put("rewards", JSONArray().apply {
            s.rewards.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("name", r.name); put("icon", r.icon)
                    put("price", r.price); put("note", r.note)
                    put("claimedCount", r.claimedCount); put("lastClaimed", r.lastClaimed)
                })
            }
        })
        put("history", JSONArray().apply {
            s.history.forEach { e ->
                put(JSONObject().apply {
                    put("time", e.time); put("label", e.label); put("amount", e.amount)
                })
            }
        })
    }

    fun fromJson(o: JSONObject): HabitState {
        val s = HabitState(
            balance = o.optInt("balance", 0), totalEarned = o.optInt("totalEarned", 0),
            totalSpent = o.optInt("totalSpent", 0), totalPenalty = o.optInt("totalPenalty", 0),
            penaltyRelapseOn = o.optBoolean("penaltyRelapseOn", true),
            penaltyRelapse = o.optInt("penaltyRelapse", 10),
            penaltyMissOn = o.optBoolean("penaltyMissOn", true),
            penaltyMiss = o.optInt("penaltyMiss", 20),
            ptsSekali = o.optInt("ptsSekali", o.optInt("ptsHabit", 10)),
            ptsHitung = o.optInt("ptsHitung", o.optInt("ptsHabit", 10)),
            ptsDurasi = o.optInt("ptsDurasi", o.optInt("ptsHabit", 10)),
            ptsSubtask = o.optInt("ptsSubtask", o.optInt("ptsHabit", 10)),
            ptsCheckin = o.optInt("ptsCheckin", 15),
            pts24h = o.optInt("pts24h", 20),
            lastProcessedDay = o.optLong("lastProcessedDay", 0L)
        )
        val habits = o.optJSONArray("habits") ?: JSONArray()
        for (i in 0 until habits.length()) {
            val h = habits.optJSONObject(i) ?: continue
            val subsArr = h.optJSONArray("subs") ?: JSONArray()
            val histObj = h.optJSONObject("history") ?: JSONObject()
            val hist = mutableMapOf<Long, Int>()
            histObj.keys().forEach { k -> k.toLongOrNull()?.let { hist[it] = histObj.optInt(k, 1) } }
            val msArr = h.optJSONArray("milestonesAwarded") ?: JSONArray()
            s.habits.add(HabitItem(
                id = h.optString("id", UUID.randomUUID().toString()),
                name = h.optString("name", "Habit"), type = h.optString("type", "sekali"),
                target = h.optInt("target", 1), unit = h.optString("unit", "kali"),
                step = h.optInt("step", 1),
                subs = (0 until subsArr.length()).mapNotNull { j ->
                    subsArr.optJSONObject(j)?.let {
                        HabitSub(it.optString("name", "subtask"), it.optInt("count", 0))
                    }
                }.toMutableList(),
                progress = h.optInt("progress", 0), periodStart = h.optLong("periodStart", 0L),
                awarded = h.optBoolean("awarded", false), streak = h.optInt("streak", 0),
                bestStreak = h.optInt("bestStreak", 0),
                repeat = h.optString("repeat", "setiap hari"),
                reminderTime = h.optString("reminderTime", ""),
                linkedTaskId = h.optString("linkedTaskId", ""),
                linkedSyncedPeriod = h.optLong("linkedSyncedPeriod", 0L),
                skipDay = h.optLong("skipDay", 0L),
                createdAt = h.optLong("createdAt", System.currentTimeMillis()),
                soberStart = h.optLong("soberStart", 0L),
                soberRecord = h.optInt("soberRecord", 0),
                relapseCount = h.optInt("relapseCount", 0),
                urgeCount = h.optInt("urgeCount", 0),
                savePerDay = h.optInt("savePerDay", 0),
                reason = h.optString("reason", ""),
                checkinDay = h.optLong("checkinDay", 0L),
                // data lama tanpa field ini: anggap hari yang sudah lewat sudah dibayar
                soberDaysAwarded = if (h.has("soberDaysAwarded"))
                    h.optInt("soberDaysAwarded", 0)
                else ((System.currentTimeMillis() - h.optLong("soberStart", 0L))
                    .coerceAtLeast(0) / 86_400_000L).toInt(),
                milestonesAwarded = (0 until msArr.length())
                    .map { msArr.optInt(it) }.toMutableSet(),
                history = hist,
                events = run {
                    val arr = h.optJSONArray("events") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { j ->
                        arr.optJSONObject(j)?.let {
                            HabitEvent(it.optLong("time", 0L), it.optString("label", ""), it.optString("note", ""))
                        }
                    }.toMutableList()
                }
            ))
        }
        val rewards = o.optJSONArray("rewards") ?: JSONArray()
        for (i in 0 until rewards.length()) {
            val r = rewards.optJSONObject(i) ?: continue
            s.rewards.add(RewardItem(
                id = r.optString("id", UUID.randomUUID().toString()),
                name = r.optString("name", "Hadiah"), icon = r.optString("icon", "🎁"),
                price = r.optInt("price", 100), note = r.optString("note", ""),
                claimedCount = r.optInt("claimedCount", 0),
                lastClaimed = r.optLong("lastClaimed", 0L)
            ))
        }
        val hist = o.optJSONArray("history") ?: JSONArray()
        for (i in 0 until hist.length()) {
            val e = hist.optJSONObject(i) ?: continue
            s.history.add(PointEntry(e.optLong("time", 0L),
                e.optString("label", ""), e.optInt("amount", 0)))
        }
        return s
    }
}
